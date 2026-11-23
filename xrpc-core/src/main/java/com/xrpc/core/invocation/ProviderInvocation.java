package com.xrpc.core.invocation;

import com.xrpc.api.invocation.Invocation;

import java.util.Map;

/**
 * Invocation view assembled from a decoded XrpcRequest on the provider side;
 * feeds the provider filter chain before reflective dispatch.
 */
public record ProviderInvocation(
        String serviceName, String group, String version, String methodName,
        String[] parameterTypes, Object[] arguments, Map<String, String> attachments,
        boolean idempotent, long timeoutMillis, int retries) implements Invocation {

    @Override
    public String serviceKey() {
        return com.xrpc.common.ServiceKey.build(group, serviceName, version);
    }
}
