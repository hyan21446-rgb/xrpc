package com.xrpc.mesh;

import com.xrpc.api.invocation.Invocation;

import java.util.Map;

/** Read-only Invocation view built from a forwarded request frame. */
record SidecarInvocation(String serviceName, String group, String version, String methodName,
                         String[] parameterTypes, Object[] arguments,
                         Map<String, String> attachments) implements Invocation {

    @Override
    public String serviceKey() {
        return group == null || group.isEmpty()
                ? serviceName + ":" + version
                : group + "/" + serviceName + ":" + version;
    }

    @Override
    public boolean idempotent() {
        return false;
    }

    @Override
    public long timeoutMillis() {
        return 3000;
    }

    @Override
    public int retries() {
        return 0;
    }
}
