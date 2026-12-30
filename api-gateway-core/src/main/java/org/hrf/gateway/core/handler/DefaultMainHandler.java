package org.hrf.gateway.core.handler;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import org.hrf.AfterHandler;
import org.hrf.BeforeHandler;
import org.hrf.MainHandler;
import org.hrf.Router;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.model.GatewayResponse;
import org.hrf.gateway.model.RequestOutcome;
import org.hrf.gateway.spi.Invoker;
import org.hrf.gateway.spi.MetricsCollector;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Core gateway pipeline:
 * router -> pre-handlers (short-circuit on rejection) -> invoker with timeout
 * -> post-handlers (finally, concurrency release + metrics) -> unified response.
 */
public class DefaultMainHandler implements MainHandler {

    private static final Logger LOG = Logger.getLogger(DefaultMainHandler.class.getName());

    private final Router router;
    private final List<BeforeHandler> beforeHandlers;
    private final List<AfterHandler> afterHandlers;
    private final Invoker invoker;
    private final MetricsCollector metricsCollector;
    private final Gson gson;
    private final ExecutorService timeoutExecutor;

    public DefaultMainHandler(Router router, List<BeforeHandler> beforeHandlers, List<AfterHandler> afterHandlers,
                              Invoker invoker, MetricsCollector metricsCollector, Gson gson,
                              ExecutorService timeoutExecutor) {
        this.router = router;
        this.beforeHandlers = sortedBefore(beforeHandlers);
        this.afterHandlers = sortedAfter(afterHandlers);
        this.invoker = invoker;
        this.metricsCollector = metricsCollector;
        this.gson = gson == null ? new Gson() : gson;
        this.timeoutExecutor = timeoutExecutor;
    }

    private static List<BeforeHandler> sortedBefore(List<BeforeHandler> handlers) {
        List<BeforeHandler> list = new ArrayList<BeforeHandler>();
        if (handlers != null) {
            for (BeforeHandler h : handlers) {
                if (h != null) {
                    list.add(h);
                }
            }
        }
        Collections.sort(list, new Comparator<BeforeHandler>() {
            @Override
            public int compare(BeforeHandler a, BeforeHandler b) {
                return Integer.compare(a.order(), b.order());
            }
        });
        return Collections.unmodifiableList(list);
    }

    private static List<AfterHandler> sortedAfter(List<AfterHandler> handlers) {
        List<AfterHandler> list = new ArrayList<AfterHandler>();
        if (handlers != null) {
            for (AfterHandler h : handlers) {
                if (h != null) {
                    list.add(h);
                }
            }
        }
        Collections.sort(list, new Comparator<AfterHandler>() {
            @Override
            public int compare(AfterHandler a, AfterHandler b) {
                return Integer.compare(a.order(), b.order());
            }
        });
        return Collections.unmodifiableList(list);
    }

    @Override
    public void handle(GatewayContext ctx) {
        if (metricsCollector != null) {
            metricsCollector.requestStarted();
        }
        Throwable failure = null;
        try {
            prepareContext(ctx);
            ApiDefinition definition = router.route(ctx);
            for (BeforeHandler handler : beforeHandlers) {
                if (ctx.isFailed()) {
                    break;
                }
                boolean passed = handler.preHandle(ctx);
                if (!passed) {
                    if (!ctx.isFailed()) {
                        ctx.reject(ErrorCode.FORBIDDEN, "request rejected by " + handler.getClass().getSimpleName());
                    }
                    break;
                }
            }
            if (!ctx.isFailed()) {
                ctx.setResult(invokeWithTimeout(definition, ctx));
            }
        } catch (GatewayException e) {
            failure = e;
            ctx.setException(e);
            if (!ctx.isFailed()) {
                ctx.reject(e.getErrorCode(), e.getMessage());
            }
        } catch (Throwable t) {
            failure = t;
            ctx.setException(t);
            if (!ctx.isFailed()) {
                if (t instanceof TimeoutException) {
                    ctx.reject(ErrorCode.SERVICE_UNAVAILABLE, "api invocation timeout");
                } else {
                    ctx.reject(ErrorCode.INTERNAL_ERROR, "internal error");
                }
            }
            LOG.log(Level.WARNING, "Unhandled gateway error for api " + ctx.getApiName(), t);
        } finally {
            ctx.setElapsedMs(Math.max(0L, (System.nanoTime() - ctx.getStartTimeNanos()) / 1_000_000L));
            if (ctx.getOutcome() == null) {
                ctx.setOutcome(ctx.isFailed() ? GatewayContext.outcomeFor(ctx.getErrorCode()) : RequestOutcome.SUCCESS);
            }
            for (AfterHandler handler : afterHandlers) {
                try {
                    handler.afterHandle(ctx, failure);
                } catch (Throwable t) {
                    LOG.log(Level.WARNING, "AfterHandler failed: " + handler.getClass().getName(), t);
                }
            }
            writeResponse(ctx);
        }
    }

    private void prepareContext(GatewayContext ctx) {
        String apiName = ctx.getRequest().getParameter("method");
        ctx.setApiName(apiName);
        String rawParams = ctx.getRequest().getParameter("params");
        ctx.setRawParams(rawParams);
        if (rawParams == null || rawParams.trim().isEmpty()) {
            ctx.getParams().clear();
            ctx.setParamsParsed(true);
            return;
        }
        try {
            com.google.gson.JsonElement element = new JsonParser().parse(rawParams);
            if (element == null || !element.isJsonObject()) {
                ctx.setParamsParseError("params must be a JSON object");
                return;
            }
            Map<String, Object> parsed = gson.fromJson(element, Map.class);
            ctx.setParams(parsed);
            ctx.setParamsParsed(true);
        } catch (Exception e) {
            ctx.setParamsParseError(e.getMessage() == null ? "malformed JSON" : e.getMessage());
        }
    }

    private Object invokeWithTimeout(ApiDefinition definition, GatewayContext ctx) throws Exception {
        long timeoutMs = definition.getTimeoutMs();
        if (timeoutExecutor == null || timeoutMs <= 0L) {
            return invoker.invoke(definition, ctx);
        }
        Future<Object> future;
        try {
            future = timeoutExecutor.submit(() -> invoker.invoke(definition, ctx));
        } catch (RejectedExecutionException e) {
            return invoker.invoke(definition, ctx);
        }
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new GatewayException(ErrorCode.SERVICE_UNAVAILABLE,
                    "api invocation timeout after " + timeoutMs + "ms");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new GatewayException(ErrorCode.SERVICE_UNAVAILABLE, "api invocation interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof GatewayException) {
                throw (GatewayException) cause;
            }
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new RuntimeException(cause);
        }
    }

    private void writeResponse(GatewayContext ctx) {
        HttpServletResponse response = ctx.getResponse();
        if (response == null || response.isCommitted()) {
            return;
        }
        try {
            response.setCharacterEncoding("UTF-8");
            response.setContentType("application/json; charset=utf-8");
            response.setHeader("X-Request-Id", ctx.getRequestId());
            ErrorCode errorCode = ctx.isFailed() ? ctx.getErrorCode() : ErrorCode.SUCCESS;
            GatewayResponse payload;
            if (errorCode == ErrorCode.SUCCESS) {
                Object data = null;
                if (ctx.getResult() != null) {
                    try {
                        data = gson.toJsonTree(ctx.getResult());
                    } catch (Exception e) {
                        LOG.log(Level.WARNING, "Unable to serialize result for api " + ctx.getApiName(), e);
                        errorCode = ErrorCode.INTERNAL_ERROR;
                        ctx.setErrorCode(errorCode);
                        ctx.setErrorMessage("response serialization failed");
                        ctx.setOutcome(RequestOutcome.SYSTEM_ERROR);
                        payload = GatewayResponse.error(errorCode, ctx.getErrorMessage(), ctx.getRequestId());
                        response.setStatus(errorCode.getHttpStatus());
                        writeJson(response, payload);
                        return;
                    }
                }
                payload = GatewayResponse.success(data, ctx.getRequestId());
            } else {
                String message = ctx.getErrorMessage() == null ? errorCode.getDefaultMessage() : ctx.getErrorMessage();
                payload = GatewayResponse.error(errorCode, message, ctx.getRequestId());
            }
            response.setStatus(errorCode.getHttpStatus());
            writeJson(response, payload);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to write gateway response", e);
        }
    }

    private void writeJson(HttpServletResponse response, GatewayResponse payload) throws IOException {
        byte[] bytes = gson.toJson(payload).getBytes(StandardCharsets.UTF_8);
        response.getOutputStream().write(bytes);
        response.getOutputStream().flush();
    }
}
