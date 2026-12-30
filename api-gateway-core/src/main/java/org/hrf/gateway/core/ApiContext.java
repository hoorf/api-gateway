package org.hrf.gateway.core;

import org.hrf.gateway.core.annotation.MappingApi;
import org.hrf.gateway.registry.ApiRegistry;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.util.Assert;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * @author Administrator
 * @deprecated replaced by {@link GatewayEngine} / {@link ApiRegistry}; kept as
 * a thread-safe compatibility facade for legacy manual initialization.
 */
@Deprecated
public class ApiContext {

    private static volatile ApplicationContext springContext;
    private static volatile ApiRegistry legacyRegistry = new ApiRegistry();

    public static void init(ApplicationContext applicationContext) {
        Assert.notNull(applicationContext, "could not load spring context");
        springContext = applicationContext;
        ApiRegistry scanned = new ApiRegistry();
        List<org.hrf.gateway.model.ApiDefinition> definitions =
                new ArrayList<org.hrf.gateway.model.ApiDefinition>();
        Map<String, Method> methods = new LinkedHashMap<String, Method>();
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
            for (Method method : AopUtils.getTargetClass(bean).getMethods()) {
                MappingApi annotation = method.getAnnotation(MappingApi.class);
                if (annotation == null) {
                    continue;
                }
                String apiName = annotation.value() == null ? "" : annotation.value().trim();
                if (apiName.isEmpty()) {
                    apiName = method.getName();
                }
                if (methods.containsKey(apiName)) {
                    throw new IllegalStateException("Duplicate api name: " + apiName);
                }
                methods.put(apiName, method);
                org.hrf.gateway.model.ApiDefinition definition =
                        new org.hrf.gateway.model.ApiDefinition(apiName);
                definition.setTargetObject(bean);
                definition.setTargetMethod(method);
                definitions.add(definition);
            }
        }
        scanned.replaceAll(definitions);
        legacyRegistry = scanned;
    }

    public static ApplicationContext getSpringContext() {
        return springContext;
    }

    @SuppressWarnings("unchecked")
    public static <T> T getInvokerByApiName(String apiName) {
        Assert.notNull(apiName, "api name can not be null");
        org.hrf.gateway.model.ApiDefinition definition = legacyRegistry.get(apiName);
        if (definition == null) {
            throw new IllegalArgumentException("api not found: " + apiName);
        }
        return (T) definition.getTargetObject();
    }

    public static Method getApiMethodByName(String apiName) {
        Assert.notNull(apiName, "api name can not be null");
        org.hrf.gateway.model.ApiDefinition definition = legacyRegistry.get(apiName);
        if (definition == null) {
            throw new IllegalArgumentException("api not found: " + apiName);
        }
        return definition.getTargetMethod();
    }
}
