package com.xrpc.core.server;

import com.xrpc.api.XrpcConstants;
import com.xrpc.common.ServiceKey;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Provider-side in-process service table: serviceKey -> implementation with a
 * pre-resolved method index. Method keys are {@code name(paramType,paramType)}
 * with fully-qualified type names, matching the wire {@code XrpcRequest}.
 */
public final class ServiceRepository {

    public record ServiceEntry(Class<?> interfaceClass, Object impl,
                               Map<String, MethodEntry> methods) {
    }

    public record MethodEntry(Method method, boolean idempotent) {
    }

    private final ConcurrentHashMap<String, ServiceEntry> services = new ConcurrentHashMap<>();

    public void register(Class<?> interfaceClass, Object impl, String group, String version) {
        String serviceKey = ServiceKey.build(group, interfaceClass.getName(), version);
        ConcurrentHashMap<String, MethodEntry> methods = new ConcurrentHashMap<>();
        for (Method method : interfaceClass.getMethods()) {
            try {
                method.setAccessible(true);
            } catch (Exception ignored) {
                // module system may deny; invocation will surface the failure
            }
            methods.put(methodKey(method), new MethodEntry(method,
                    method.isAnnotationPresent(com.xrpc.api.annotation.XrpcIdempotent.class)));
        }
        services.put(serviceKey, new ServiceEntry(interfaceClass, impl, methods));
    }

    public ServiceEntry find(String serviceKey) {
        return services.get(serviceKey);
    }

    public MethodEntry findMethod(String serviceKey, String methodName, String[] parameterTypes) {
        ServiceEntry entry = services.get(serviceKey);
        if (entry == null) {
            return null;
        }
        StringBuilder key = new StringBuilder(methodName).append('(');
        for (int i = 0; i < parameterTypes.length; i++) {
            if (i > 0) {
                key.append(',');
            }
            key.append(parameterTypes[i]);
        }
        return entry.methods().get(key.append(')').toString());
    }

    public static String methodKey(Method method) {
        StringBuilder key = new StringBuilder(method.getName()).append('(');
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            if (i > 0) {
                key.append(',');
            }
            key.append(types[i].getName());
        }
        return key.append(')').toString();
    }

    public int size() {
        return services.size();
    }
}
