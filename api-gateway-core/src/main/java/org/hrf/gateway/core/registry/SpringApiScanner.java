package org.hrf.gateway.core.registry;

import org.hrf.gateway.core.annotation.MappingApi;
import org.hrf.gateway.core.config.ApiRuleConfig;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.LimitConfig;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.AuthMode;
import org.hrf.gateway.model.InvokeType;
import org.hrf.gateway.model.ParamDefinition;
import org.hrf.gateway.model.ParamRule;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.core.LocalVariableTableParameterNameDiscoverer;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Scans Spring beans for {@link MappingApi} methods, detects duplicate API
 * names at startup and merges configuration rules into {@link ApiDefinition}s.
 */
public class SpringApiScanner {

    private final ApplicationContext applicationContext;
    private final LocalVariableTableParameterNameDiscoverer parameterNameDiscoverer =
            new LocalVariableTableParameterNameDiscoverer();

    public SpringApiScanner(ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    /** First pass: discover annotated methods and their API names. */
    public Map<String, ScannedMethod> scanAnnotated() {
        Map<String, ScannedMethod> scanned = new LinkedHashMap<String, ScannedMethod>();
        for (String beanName : applicationContext.getBeanDefinitionNames()) {
            Object bean;
            try {
                bean = applicationContext.getBean(beanName);
            } catch (RuntimeException e) {
                continue;
            }
            if (bean == null) {
                continue;
            }
            Class<?> targetClass = AopUtils.getTargetClass(bean);
            for (Method method : targetClass.getMethods()) {
                MappingApi annotation = method.getAnnotation(MappingApi.class);
                if (annotation == null) {
                    continue;
                }
                String apiName = annotation.value() == null ? "" : annotation.value().trim();
                if (apiName.isEmpty()) {
                    apiName = method.getName();
                }
                ScannedMethod previous = scanned.put(apiName, new ScannedMethod(apiName, bean, method));
                if (previous != null) {
                    throw new IllegalStateException("Duplicate api name '" + apiName + "' mapped by "
                            + previous.getMethod().getDeclaringClass().getName() + "#" + previous.getMethod().getName()
                            + " and " + method.getDeclaringClass().getName() + "#" + method.getName());
                }
                method.setAccessible(true);
            }
        }
        return scanned;
    }

    /** Second pass: build final definitions merged with the resolved settings. */
    public List<ApiDefinition> buildDefinitions(Map<String, ScannedMethod> scanned, GatewaySettings settings) {
        List<ApiDefinition> definitions = new ArrayList<ApiDefinition>();
        for (ScannedMethod sm : scanned.values()) {
            ApiRuleConfig rule = settings.getApiRules().get(sm.apiName);
            ApiDefinition definition = new ApiDefinition(sm.apiName);
            definition.setTargetObject(sm.bean);
            definition.setTargetMethod(sm.method);
            definition.setParams(discoverParams(sm.method));
            applyRule(definition, rule, settings);
            definitions.add(definition);
        }
        // Config-only remote APIs
        for (ApiRuleConfig rule : settings.getApiRules().values()) {
            if (scanned.containsKey(rule.getApiName())) {
                continue;
            }
            boolean remote = rule.getInvokeType() == InvokeType.REMOTE_HTTP || !rule.getRemoteUrls().isEmpty();
            if (!remote) {
                continue;
            }
            ApiDefinition definition = new ApiDefinition(rule.getApiName());
            applyRule(definition, rule, settings);
            definitions.add(definition);
        }
        return definitions;
    }

    private void applyRule(ApiDefinition definition, ApiRuleConfig rule, GatewaySettings settings) {
        LimitConfig effective = settings.getDefaults().copy();
        if (rule != null) {
            effective.mergeFrom(rule.getLimits());
            if (rule.getAuthMode() != null) {
                definition.setAuthMode(rule.getAuthMode());
                definition.setAuthExplicit(true);
            } else {
                definition.setAuthMode(settings.isAuthEnabled() ? AuthMode.REQUIRED : AuthMode.NONE);
            }
            definition.setParamRules(new LinkedHashMap<String, ParamRule>(rule.getParamRules()));
            if (rule.getInvokeType() != null) {
                definition.setInvokeType(rule.getInvokeType());
            }
            definition.setRemoteUrls(new ArrayList<String>(rule.getRemoteUrls()));
            if (rule.getRemoteMethod() != null) {
                definition.setRemoteMethod(rule.getRemoteMethod());
            }
            if (rule.getRemoteRetries() != null) {
                definition.setRemoteRetries(rule.getRemoteRetries());
            }
            if (rule.getRemoteConnectTimeoutMs() != null) {
                definition.setRemoteConnectTimeoutMs(rule.getRemoteConnectTimeoutMs());
            }
            if (rule.getRemoteReadTimeoutMs() != null) {
                definition.setRemoteReadTimeoutMs(rule.getRemoteReadTimeoutMs());
            }
            if (rule.getCircuitBreakerFailures() != null) {
                definition.setCircuitBreakerFailures(rule.getCircuitBreakerFailures());
            }
            if (rule.getCircuitBreakerResetMs() != null) {
                definition.setCircuitBreakerResetMs(rule.getCircuitBreakerResetMs());
            }
        } else {
            definition.setAuthMode(settings.isAuthEnabled() ? AuthMode.REQUIRED : AuthMode.NONE);
        }
        definition.setQps(effective.getQps());
        definition.setBurst(effective.getBurst() != null ? effective.getBurst() : effective.getQps());
        definition.setDailyQuota(effective.getDailyQuota());
        definition.setMonthlyQuota(effective.getMonthlyQuota());
        definition.setMaxConcurrency(effective.getMaxConcurrency());
        definition.setTimeoutMs(effective.getTimeoutMs() == null ? 3000L : effective.getTimeoutMs());
        definition.setWaitTimeoutMs(effective.getWaitTimeoutMs() == null ? 0L : effective.getWaitTimeoutMs());
        if (effective.getConcurrencyKey() != null) {
            definition.setConcurrencyKey(effective.getConcurrencyKey());
        }
        if (rule == null || rule.getInvokeType() == null) {
            if (!definition.getRemoteUrls().isEmpty()) {
                definition.setInvokeType(InvokeType.REMOTE_HTTP);
            }
        }
    }

    private List<ParamDefinition> discoverParams(Method method) {
        String[] names = parameterNameDiscoverer.getParameterNames(method);
        Class<?>[] types = method.getParameterTypes();
        if (types.length == 0) {
            return Collections.emptyList();
        }
        List<ParamDefinition> params = new ArrayList<ParamDefinition>(types.length);
        for (int i = 0; i < types.length; i++) {
            String name = names != null && i < names.length && names[i] != null ? names[i] : "arg" + i;
            params.add(new ParamDefinition(name, i, types[i]));
        }
        return params;
    }

    public static final class ScannedMethod {
        private final String apiName;
        private final Object bean;
        private final Method method;

        public ScannedMethod(String apiName, Object bean, Method method) {
            this.apiName = apiName;
            this.bean = bean;
            this.method = method;
        }

        public String getApiName() {
            return apiName;
        }

        public Object getBean() {
            return bean;
        }

        public Method getMethod() {
            return method;
        }
    }
}
