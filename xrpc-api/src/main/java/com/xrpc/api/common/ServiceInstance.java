package com.xrpc.api.common;

import java.util.Map;
import java.util.Objects;

/**
 * Addressable provider instance of a service. Part of the compat-committed API.
 */
public final class ServiceInstance {

    private final String instanceId;
    private final String host;
    private final int port;
    private final Map<String, String> metadata;

    public ServiceInstance(String instanceId, String host, int port, Map<String, String> metadata) {
        this.instanceId = Objects.requireNonNull(instanceId, "instanceId");
        this.host = Objects.requireNonNull(host, "host");
        this.port = port;
        this.metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public static ServiceInstance of(String host, int port) {
        return new ServiceInstance(host + ":" + port, host, port, Map.of());
    }

    public String instanceId() {
        return instanceId;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public Map<String, String> metadata() {
        return metadata;
    }

    public String address() {
        return host + ":" + port;
    }

    public int weight() {
        String w = metadata.get("weight");
        return w == null ? 100 : Integer.parseInt(w);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ServiceInstance that && instanceId.equals(that.instanceId);
    }

    @Override
    public int hashCode() {
        return instanceId.hashCode();
    }

    @Override
    public String toString() {
        return "ServiceInstance{" + instanceId + ", metadata=" + metadata + '}';
    }
}
