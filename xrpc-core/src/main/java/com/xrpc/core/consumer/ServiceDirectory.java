package com.xrpc.core.consumer;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Registry;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Consumer-side address snapshot for one serviceKey. Two modes:
 * registry-subscribed (push-updated) or direct-URL (fixed single instance).
 * The volatile snapshot doubles as the registry-outage fallback (Phase 3 adds
 * disk persistence of it).
 */
public final class ServiceDirectory implements Registry.NotifyListener {

    private final String serviceKey;
    private final Registry registry;
    private final List<ServiceInstance> direct;
    private volatile List<ServiceInstance> instances = List.of();

    private ServiceDirectory(String serviceKey, Registry registry, List<ServiceInstance> direct) {
        this.serviceKey = serviceKey;
        this.registry = registry;
        this.direct = direct;
    }

    public static ServiceDirectory directUrl(String host, int port) {
        return new ServiceDirectory("direct", null, List.of(ServiceInstance.of(host, port)));
    }

    public static ServiceDirectory subscribe(Registry registry, String serviceKey) throws Exception {
        ServiceDirectory directory = new ServiceDirectory(serviceKey, registry, null);
        registry.subscribe(serviceKey, directory);
        return directory;
    }

    @Override
    public void onInstancesChanged(String serviceKey, List<ServiceInstance> instances) {
        this.instances = List.copyOf(instances);
    }

    public List<ServiceInstance> instances() {
        return direct != null ? direct : instances;
    }

    public void close() {
        if (registry != null) {
            try {
                registry.unsubscribe(serviceKey, this);
            } catch (Exception ignored) {
                // best effort during shutdown
            }
        }
    }
}
