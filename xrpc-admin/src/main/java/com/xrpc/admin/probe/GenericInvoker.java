package com.xrpc.admin.probe;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xrpc.api.generic.GenericService;
import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Service-test remote mode: interface-free invocation through the real network
 * stack (serialization, timeout, breaker) against a chosen provider instance.
 */
@Component
public class GenericInvoker {

    private final ObjectMapper mapper = new ObjectMapper();
    private final XrpcBootstrap bootstrap = XrpcBootstrap.start(
            XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
    private final Map<String, GenericService> refs = new ConcurrentHashMap<>();

    /** @param serviceKey [group/]interface:version (group omitted in this build) */
    public String invoke(String serviceKey, String host, int port,
                         String method, String[] parameterTypes, List<String> args) {
        try {
            int colon = serviceKey.lastIndexOf(':');
            String interfaceName = colon > 0 ? serviceKey.substring(0, colon) : serviceKey;
            String version = colon > 0 ? serviceKey.substring(colon + 1) : "";
            String refKey = host + ":" + port + "|" + serviceKey;
            GenericService service = refs.computeIfAbsent(refKey, k -> bootstrap.referGeneric(
                    interfaceName, version, ReferenceConfig.create()
                            .url(host + ":" + port).timeoutMillis(3000).retries(0)));
            Object[] genericArgs = new Object[args == null ? 0 : args.size()];
            for (int i = 0; i < genericArgs.length; i++) {
                genericArgs[i] = mapper.readValue(args.get(i), Object.class);
            }
            Object result = service.$invoke(method, parameterTypes, genericArgs);
            Map<String, Object> ok = new java.util.LinkedHashMap<>();
            ok.put("ok", true);
            ok.put("result", result);
            ok.put("mode", "remote");
            return mapper.writeValueAsString(ok);
        } catch (Throwable t) {
            Throwable cause = t;
            while (cause.getCause() != null && cause.getCause() != cause) {
                cause = cause.getCause();
            }
            try {
                return mapper.writeValueAsString(Map.of("ok", false,
                        "error", String.valueOf(cause.getMessage()), "mode", "remote"));
            } catch (Exception ignored) {
                return "{\"ok\":false,\"error\":\"remote invocation failed\"}";
            }
        }
    }
}
