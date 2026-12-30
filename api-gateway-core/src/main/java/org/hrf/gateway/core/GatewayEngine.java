package org.hrf.gateway.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.hrf.AfterHandler;
import org.hrf.BeforeHandler;
import org.hrf.Router;
import org.hrf.gateway.core.auth.LocalCredentialStore;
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
import org.hrf.gateway.core.registry.SpringApiScanner;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.registry.ApiRegistry;
import org.hrf.gateway.spi.ConcurrencyLimiter;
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
    private final LocalCredentialStore credentialStore;
    private final InMemoryMetricsCollector metricsCollector;
    private final ExecutorService timeoutExecutor;
    private final RedisClient redisClient;
    private final RedisConcurrencyLimiter redisConcurrencyLimiter;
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
                          GatewayProperties properties, GatewaySettings initial, boolean distributed) {
        this.environment = environment;
        this.properties = properties;
        this.ruleConfigLoader = new RuleConfigLoader(environment, properties);
        this.scanner = new SpringApiScanner(applicationContext);
        this.settingsHolder = new SettingsHolder(initial);
        this.credentialStore = new LocalCredentialStore(initial.getCredentials());
        this.metricsCollector = new InMemoryMetricsCollector();
        this.timeoutExecutor = Executors.newFixedThreadPool(Math.max(4, Runtime.getRuntime().availableProcessors() * 2),
                daemonFactory("gateway-invoke"));

        if (distributed) {
            this.redisClient = new RedisClient(initial.getRedis());
            boolean failOpen = initial.getRedis().isFailOpen();
            NonceStore nonceStore = new RedisNonceStore(redisClient, failOpen);
            RateLimiter rateLimiter = new RedisRateLimiter(redisClient, failOpen);
            QuotaCounter quotaCounter = new RedisQuotaCounter(redisClient, failOpen);
            this.redisConcurrencyLimiter = new RedisConcurrencyLimiter(redisClient, initial.getRedis());
            buildPipeline(nonceStore, rateLimiter, quotaCounter, redisConcurrencyLimiter);
        } else {
            this.redisClient = null;
            this.redisConcurrencyLimiter = null;
            buildPipeline(new LocalNonceStore(), new LocalRateLimiter(), new LocalQuotaCounter(),
                    new LocalConcurrencyLimiter());
        }
    }

    private void buildPipeline(NonceStore nonceStore, RateLimiter rateLimiter, QuotaCounter quotaCounter,
                               ConcurrencyLimiter concurrencyLimiter) {
        SignatureAuthentication authentication =
                new SignatureAuthentication(credentialStore, nonceStore, settingsHolder);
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
        GatewayProperties props = properties == null ? new GatewayProperties() : properties;
        RuleConfigLoader loader = new RuleConfigLoader(environment, props);
        GatewaySettings initial = loader.load();
        GatewayEngine engine = new GatewayEngine(applicationContext, environment, props, initial, initial.isDistributed());
        Gson gson = new GsonBuilder().serializeNulls().create();
        RoutingInvoker invoker = new RoutingInvoker(new LocalSpringInvoker(gson), new HttpRemoteInvoker(gson));
        engine.mainHandler = new DefaultMainHandler(engine.router, engine.beforeHandlers, engine.afterHandlers,
                invoker, engine.metricsCollector, gson, engine.timeoutExecutor);
        return engine;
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
            credentialStore.replaceAll(settings.getCredentials());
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
            credentialStore.replaceAll(settings.getCredentials());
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
        if (configRefreshScheduler != null) {
            configRefreshScheduler.shutdownNow();
        }
        if (redisConcurrencyLimiter != null) {
            redisConcurrencyLimiter.close();
        }
        if (redisClient != null) {
            redisClient.close();
        }
        metricsCollector.stop();
        timeoutExecutor.shutdownNow();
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
