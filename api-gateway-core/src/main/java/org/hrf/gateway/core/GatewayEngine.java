package org.hrf.gateway.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.hrf.AfterHandler;
import org.hrf.Authentication;
import org.hrf.BeforeHandler;
import org.hrf.Router;
import org.hrf.gateway.core.admin.CredentialAdminService;
import org.hrf.gateway.core.admin.JulAdminAuditSink;
import org.hrf.gateway.core.auth.CachingCredentialStore;
import org.hrf.gateway.core.auth.DynamicCredentialStore;
import org.hrf.gateway.core.auth.DynamicRecord;
import org.hrf.gateway.core.auth.FileCredentialStateStore;
import org.hrf.gateway.core.auth.LocalNonceStore;
import org.hrf.gateway.core.auth.RedisNonceStore;
import org.hrf.gateway.core.auth.SignatureAuthentication;
import org.hrf.gateway.core.config.GatewayProperties;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.RuleConfigLoader;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.core.handler.AccessLimitHandler;
import org.hrf.gateway.core.handler.AuthenticationHandler;
import org.hrf.gateway.core.handler.ConcurrencyLimitHandler;
import org.hrf.gateway.core.handler.ConcurrencyReleaseHandler;
import org.hrf.gateway.core.handler.DefaultBlackListCheck;
import org.hrf.gateway.core.handler.DefaultMainHandler;
import org.hrf.gateway.core.handler.DefaultParameterCheck;
import org.hrf.gateway.core.handler.MetricsAfterHandler;
import org.hrf.gateway.core.invoke.HttpRemoteInvoker;
import org.hrf.gateway.core.invoke.LocalSpringInvoker;
import org.hrf.gateway.core.invoke.RoutingInvoker;
import org.hrf.gateway.core.limit.LocalConcurrencyLimiter;
import org.hrf.gateway.core.limit.LocalQuotaCounter;
import org.hrf.gateway.core.limit.LocalRateLimiter;
import org.hrf.gateway.core.limit.RedisConcurrencyLimiter;
import org.hrf.gateway.core.limit.RedisQuotaCounter;
import org.hrf.gateway.core.limit.RedisRateLimiter;
import org.hrf.gateway.core.metrics.InMemoryMetricsCollector;
import org.hrf.gateway.core.redis.RedisClient;
import org.hrf.gateway.core.http.RequestBodyParser;
import org.hrf.gateway.core.registry.SpringApiScanner;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.registry.ApiRegistry;
import org.hrf.gateway.spi.ConcurrencyLimiter;
import org.hrf.gateway.spi.CredentialStore;
import org.hrf.gateway.spi.Invoker;
import org.hrf.gateway.spi.MetricsCollector;
import org.hrf.gateway.spi.NonceStore;
import org.hrf.gateway.spi.QuotaCounter;
import org.hrf.gateway.spi.RateLimiter;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import redis.clients.jedis.Jedis;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Wires the whole gateway together (SPI implementations chosen by
 * {@code gateway.mode}), initializes the API registry at startup after all
 * singleton beans exist, and exposes request handling plus config refresh.
 */
public class GatewayEngine implements SmartInitializingSingleton {

    private static final Logger LOG = Logger.getLogger(GatewayEngine.class.getName());

    private final GatewayProperties properties;
    private final SettingsHolder settingsHolder;
    private final ApiRegistry registry = new ApiRegistry();
    private final Router router = new Router(registry);
    private final SpringApiScanner scanner;
    private final RuleConfigLoader ruleConfigLoader;
    private final CredentialStore credentialStore;
    private final DynamicCredentialStore dynamicCredentialStore;
    private final CachingCredentialStore credentialCache;
    private final CredentialAdminService credentialAdminService;
    private final MetricsCollector metricsCollector;
    private final boolean ownsMetricsCollector;
    private final ExecutorService timeoutExecutor;
    private final RedisClient redisClient;
    private final RedisConcurrencyLimiter redisConcurrencyLimiter;
    private final ConcurrencyLimiter concurrencyLimiter;
    private final Gson gson;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final List<BeforeHandler> beforeHandlers = new ArrayList<BeforeHandler>();
    private final List<AfterHandler> afterHandlers = new ArrayList<AfterHandler>();
    private final Object initLock = new Object();
    private final Environment environment;
    private DefaultMainHandler mainHandler;
    private volatile boolean initialized;
    private volatile Map<String, SpringApiScanner.ScannedMethod> scannedMethods;
    private volatile String currentVersion;
    private ScheduledExecutorService configRefreshScheduler;
    private long scheduledRefreshMs = -1L;

    private GatewayEngine(ApplicationContext applicationContext, Environment environment,
                          GatewayProperties properties, GatewaySettings initial, GatewayComponents components) {
        GatewayComponents resolved = components == null ? GatewayComponents.empty() : components;
        this.environment = environment;
        this.properties = properties;
        this.gson = new GsonBuilder().serializeNulls().create();
        this.ruleConfigLoader = new RuleConfigLoader(environment, properties);
        this.scanner = new SpringApiScanner(applicationContext);
        this.settingsHolder = new SettingsHolder(initial);
        this.timeoutExecutor = Executors.newFixedThreadPool(Math.max(4, Runtime.getRuntime().availableProcessors() * 2),
                daemonFactory("gateway-invoke"));

        // Ownership: components supplied through GatewayComponents belong to
        // the caller and are never overwritten, closed or stopped here.
        CredentialStore customCredentialStore = resolved.getCredentialStore();
        if (customCredentialStore != null) {
            // Injected stores are used directly; the engine never reads or
            // writes gateway.auth.state-file and does not wrap them in a cache.
            this.dynamicCredentialStore = null;
            this.credentialCache = null;
            this.credentialStore = customCredentialStore;
        } else {
            String stateFile = initial.getStateFile();
            DynamicCredentialStore dynamic;
            if (stateFile != null && !stateFile.trim().isEmpty()) {
                String encryptionKey = initial.getEncryptionKey();
                if (encryptionKey == null || encryptionKey.trim().isEmpty()) {
                    throw new IllegalStateException(
                            "gateway.auth.encryption-key is required when gateway.auth.state-file is configured");
                }
                FileCredentialStateStore stateStore = new FileCredentialStateStore(stateFile.trim(), encryptionKey);
                Map<String, DynamicRecord> initialRecords = stateStore.load();
                dynamic = new DynamicCredentialStore(initial.getCredentials(), initialRecords, stateStore);
            } else {
                LOG.warning("gateway.auth.state-file is empty; runtime credential changes will be lost on restart");
                dynamic = new DynamicCredentialStore(initial.getCredentials());
            }
            this.dynamicCredentialStore = dynamic;
            if (initial.getCredentialCacheSeconds() > 0L) {
                this.credentialCache = new CachingCredentialStore(dynamic, initial.getCredentialCacheSeconds());
                this.credentialStore = this.credentialCache;
            } else {
                this.credentialCache = null;
                this.credentialStore = dynamic;
            }
        }
        CredentialStore credentialAdminSource = customCredentialStore != null
                ? customCredentialStore : this.dynamicCredentialStore;
        this.credentialAdminService = new CredentialAdminService(credentialAdminSource,
                this.credentialCache, new JulAdminAuditSink(), initial.getSecretMinLength());

        if (resolved.getMetricsCollector() != null) {
            this.metricsCollector = resolved.getMetricsCollector();
            this.ownsMetricsCollector = false;
        } else {
            this.metricsCollector = new InMemoryMetricsCollector();
            this.ownsMetricsCollector = true;
        }

        boolean distributed = initial.isDistributed();
        boolean needRedis = distributed
                && (resolved.getNonceStore() == null
                || resolved.getRateLimiter() == null
                || resolved.getQuotaCounter() == null
                || resolved.getConcurrencyLimiter() == null
                || initial.getConfigRefreshIntervalMs() > 0L);
        this.redisClient = needRedis ? new RedisClient(initial.getRedis()) : null;
        boolean failOpen = initial.getRedis().isFailOpen();

        NonceStore nonceStore = resolved.getNonceStore();
        if (nonceStore == null) {
            nonceStore = distributed ? new RedisNonceStore(redisClient, failOpen) : new LocalNonceStore();
        }
        RateLimiter rateLimiter = resolved.getRateLimiter();
        if (rateLimiter == null) {
            rateLimiter = distributed ? new RedisRateLimiter(redisClient, failOpen) : new LocalRateLimiter();
        }
        QuotaCounter quotaCounter = resolved.getQuotaCounter();
        if (quotaCounter == null) {
            quotaCounter = distributed ? new RedisQuotaCounter(redisClient, failOpen) : new LocalQuotaCounter();
        }
        if (resolved.getConcurrencyLimiter() != null) {
            this.redisConcurrencyLimiter = null;
            this.concurrencyLimiter = resolved.getConcurrencyLimiter();
        } else if (distributed) {
            this.redisConcurrencyLimiter = new RedisConcurrencyLimiter(redisClient, initial.getRedis());
            this.concurrencyLimiter = this.redisConcurrencyLimiter;
        } else {
            this.redisConcurrencyLimiter = null;
            this.concurrencyLimiter = new LocalConcurrencyLimiter();
        }

        Authentication authentication = resolved.getAuthentication();
        if (authentication == null) {
            authentication = new SignatureAuthentication(this.credentialStore, nonceStore, this.settingsHolder);
        }
        buildPipeline(authentication, rateLimiter, quotaCounter, this.concurrencyLimiter);

        Invoker invoker = resolved.getInvoker();
        if (invoker == null) {
            invoker = new RoutingInvoker(new LocalSpringInvoker(this.gson), new HttpRemoteInvoker(this.gson));
        }
        this.mainHandler = new DefaultMainHandler(router, beforeHandlers, afterHandlers, invoker,
                metricsCollector, this.gson, timeoutExecutor, new RequestBodyParser(settingsHolder, this.gson));
    }

    private void buildPipeline(Authentication authentication, RateLimiter rateLimiter, QuotaCounter quotaCounter,
                               ConcurrencyLimiter concurrencyLimiter) {
        beforeHandlers.add(new DefaultBlackListCheck(settingsHolder));
        beforeHandlers.add(new AuthenticationHandler(authentication, settingsHolder));
        beforeHandlers.add(new AccessLimitHandler(rateLimiter, quotaCounter, settingsHolder));
        beforeHandlers.add(new ConcurrencyLimitHandler(concurrencyLimiter, settingsHolder));
        beforeHandlers.add(new DefaultParameterCheck());
        afterHandlers.add(new ConcurrencyReleaseHandler());
        afterHandlers.add(new MetricsAfterHandler(metricsCollector));
    }

    public static GatewayEngine create(ApplicationContext applicationContext, Environment environment,
                                       GatewayProperties properties) {
        return create(applicationContext, environment, properties, GatewayComponents.empty());
    }

    public static GatewayEngine create(ApplicationContext applicationContext, Environment environment,
                                       GatewayProperties properties, GatewayComponents components) {
        GatewayProperties props = properties == null ? new GatewayProperties() : properties;
        RuleConfigLoader loader = new RuleConfigLoader(environment, props);
        GatewaySettings initial = loader.load();
        return new GatewayEngine(applicationContext, environment, props, initial, components);
    }

    @Override
    public void afterSingletonsInstantiated() {
        ensureInitialized();
    }

    public void ensureInitialized() {
        if (initialized) {
            return;
        }
        synchronized (initLock) {
            if (initialized) {
                return;
            }
            Map<String, SpringApiScanner.ScannedMethod> scanned = scanner.scanAnnotated();
            GatewaySettings settings = ruleConfigLoader.load(scanned.keySet());
            List<ApiDefinition> definitions = scanner.buildDefinitions(scanned, settings);
            registry.replaceAll(definitions);
            settingsHolder.set(settings);
            // Default credential assembly only replaces the config baseline;
            // dynamic overrides/tombstones must survive initialization/refresh.
            if (dynamicCredentialStore != null) {
                dynamicCredentialStore.replaceConfig(settings.getCredentials());
            }
            if (credentialCache != null) {
                credentialCache.invalidateAll();
            }
            scannedMethods = scanned;
            currentVersion = settings.getConfigVersion();
            initialized = true;
            scheduleConfigRefresh(settings);
            LOG.info("Gateway initialized in " + settings.getMode() + " mode with " + registry.size() + " api(s)");
        }
    }

    /** Reloads rules/definitions atomically; keeps the previous snapshot on failure. */
    public synchronized boolean refreshConfig() {
        ensureInitialized();
        synchronized (initLock) {
            Map<String, SpringApiScanner.ScannedMethod> scanned = scannedMethods;
            if (scanned == null) {
                scanned = scanner.scanAnnotated();
            }
            GatewaySettings settings = ruleConfigLoader.load(scanned.keySet());
            List<ApiDefinition> definitions = scanner.buildDefinitions(scanned, settings);
            // replaceAll validates duplicates before swapping the snapshot
            registry.replaceAll(definitions);
            settingsHolder.set(settings);
            // Never call credentialStore.replaceAll(...) here: refresh only
            // replaces the config baseline so runtime tombstones/overrides stay.
            if (dynamicCredentialStore != null) {
                dynamicCredentialStore.replaceConfig(settings.getCredentials());
            }
            if (credentialCache != null) {
                credentialCache.invalidateAll();
            }
            scannedMethods = scanned;
            currentVersion = settings.getConfigVersion();
            scheduleConfigRefresh(settings);
            LOG.info("Gateway config refreshed: " + registry.size() + " api(s), version=" + currentVersion);
            return true;
        }
    }

    private void scheduleConfigRefresh(GatewaySettings settings) {
        long interval = settings.getConfigRefreshIntervalMs();
        if (interval <= 0L) {
            return;
        }
        if (configRefreshScheduler != null && scheduledRefreshMs == interval) {
            return;
        }
        if (configRefreshScheduler != null) {
            configRefreshScheduler.shutdownNow();
        }
        scheduledRefreshMs = interval;
        configRefreshScheduler = Executors.newSingleThreadScheduledExecutor(daemonFactory("gateway-config-refresh"));
        configRefreshScheduler.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                try {
                    pollConfigVersion();
                } catch (Exception e) {
                    LOG.log(Level.WARNING, "Gateway config poll failed", e);
                }
            }
        }, interval, interval, TimeUnit.MILLISECONDS);
    }

    private void pollConfigVersion() {
        String envVersion = environment.getProperty("gateway.config.version");
        String redisVersion = null;
        if (redisClient != null) {
            try {
                redisVersion = redisClient.execute(new RedisClient.Callback<String>() {
                    @Override
                    public String execute(Jedis jedis) {
                        return jedis.get(redisClient.key("config:version"));
                    }
                });
            } catch (Exception e) {
                LOG.log(Level.FINE, "Redis config version poll failed", e);
            }
        }
        String candidate = redisVersion != null ? redisVersion : envVersion;
        if (candidate != null && !candidate.equals(currentVersion)) {
            refreshConfig();
        }
    }

    public void handle(HttpServletRequest request, HttpServletResponse response) {
        ensureInitialized();
        String requestId = request.getHeader("X-Request-Id");
        if (requestId == null || requestId.trim().isEmpty()) {
            requestId = UUID.randomUUID().toString().replace("-", "");
        }
        GatewayContext ctx = new GatewayContext(request, response, requestId);
        ctx.setClientIp(request.getRemoteAddr());
        mainHandler.handle(ctx);
    }

    public void handle(GatewayContext ctx) {
        ensureInitialized();
        mainHandler.handle(ctx);
    }

    public SettingsHolder getSettingsHolder() {
        return settingsHolder;
    }

    public CredentialStore getCredentialStore() {
        return credentialStore;
    }

    public CredentialAdminService getCredentialAdminService() {
        return credentialAdminService;
    }

    public MetricsCollector getMetricsCollector() {
        return metricsCollector;
    }

    public ApiRegistry getRegistry() {
        return registry;
    }

    public Router getRouter() {
        return router;
    }

    public GatewayProperties getProperties() {
        return properties;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (configRefreshScheduler != null) {
            try {
                configRefreshScheduler.shutdownNow();
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "Failed to close config refresh scheduler", t);
            }
            configRefreshScheduler = null;
        }
        if (redisConcurrencyLimiter != null) {
            try {
                redisConcurrencyLimiter.close();
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "Failed to close Redis concurrency limiter", t);
            }
        }
        if (redisClient != null) {
            try {
                redisClient.close();
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "Failed to close Redis client", t);
            }
        }
        if (ownsMetricsCollector) {
            try {
                metricsCollector.stop();
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "Failed to stop metrics collector", t);
            }
        }
        try {
            timeoutExecutor.shutdownNow();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "Failed to shut down timeout executor", t);
        }
    }

    private static ThreadFactory daemonFactory(final String prefix) {
        return new ThreadFactory() {
            private int counter;

            @Override
            public synchronized Thread newThread(Runnable r) {
                Thread thread = new Thread(r, prefix + "-" + (++counter));
                thread.setDaemon(true);
                return thread;
            }
        };
    }

    static void writeStartupError(HttpServletResponse response, String message) {
        try {
            response.setStatus(500);
            response.setCharacterEncoding("UTF-8");
            response.setContentType("application/json; charset=utf-8");
            String body = "{\"code\":\"500\",\"message\":\"" + message.replace("\"", "'")
                    + "\",\"data\":null,\"requestId\":\"\"}";
            response.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            response.getOutputStream().flush();
        } catch (IOException ignored) {
        }
    }
}
