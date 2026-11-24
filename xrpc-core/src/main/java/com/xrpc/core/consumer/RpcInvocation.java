package com.xrpc.core.consumer;

import com.xrpc.api.invocation.Invocation;
import com.xrpc.common.ServiceKey;

import java.util.Map;

/**
 * Mutable-by-construction Invocation snapshot for one consumer call.
 */
public final class RpcInvocation implements Invocation {

    private final String serviceName;
    private final String group;
    private final String version;
    private final String methodName;
    private final String[] parameterTypes;
    private final Object[] arguments;
    private final Map<String, String> attachments;
    private final boolean idempotent;
    private final long timeoutMillis;
    private final int retries;
    private final boolean oneway;

    public RpcInvocation(String serviceName, String group, String version, String methodName,
                         String[] parameterTypes, Object[] arguments, Map<String, String> attachments,
                         boolean idempotent, long timeoutMillis, int retries) {
        this(serviceName, group, version, methodName, parameterTypes, arguments, attachments,
                idempotent, timeoutMillis, retries, false);
    }

    public RpcInvocation(String serviceName, String group, String version, String methodName,
                         String[] parameterTypes, Object[] arguments, Map<String, String> attachments,
                         boolean idempotent, long timeoutMillis, int retries, boolean oneway) {
        this.serviceName = serviceName;
        this.group = group;
        this.version = version;
        this.methodName = methodName;
        this.parameterTypes = parameterTypes;
        this.arguments = arguments;
        this.attachments = attachments;
        this.idempotent = idempotent;
        this.timeoutMillis = timeoutMillis;
        this.retries = retries;
        this.oneway = oneway;
    }

    @Override
    public String serviceName() {
        return serviceName;
    }

    @Override
    public String group() {
        return group;
    }

    @Override
    public String version() {
        return version;
    }

    @Override
    public String methodName() {
        return methodName;
    }

    @Override
    public String[] parameterTypes() {
        return parameterTypes;
    }

    @Override
    public Object[] arguments() {
        return arguments;
    }

    @Override
    public Map<String, String> attachments() {
        return attachments;
    }

    @Override
    public String serviceKey() {
        return ServiceKey.build(group, serviceName, version);
    }

    @Override
    public boolean idempotent() {
        return idempotent;
    }

    @Override
    public long timeoutMillis() {
        return timeoutMillis;
    }

    @Override
    public int retries() {
        return retries;
    }

    @Override
    public boolean oneway() {
        return oneway;
    }
}
