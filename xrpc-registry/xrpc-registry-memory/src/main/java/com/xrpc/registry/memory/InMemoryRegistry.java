package com.xrpc.registry.memory;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Registry;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * JVM-local registry: shared static tables so providers and consumers in the
 * same process see each other. Used by tests and by the no-registry local mode;
 * never for production discovery.
 */
public class InMemoryRegistry implements Registry {

    private static final ConcurrentHashMap<String, CopyOnWriteArrayList<ServiceInstance>> SERVICES =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, CopyOnWriteArrayList<NotifyListener>> LISTENERS =
            new ConcurrentHashMap<>();

    @Override
    public void register(String serviceKey, ServiceInstance instance) {
        SERVICES.computeIfAbsent(serviceKey, k -> new CopyOnWriteArrayList<>())
                .addIfAbsent(instance);
        notify(serviceKey);
    }

    @Override
    public void unregister(String serviceKey, ServiceInstance instance) {
        List<ServiceInstance> instances = SERVICES.get(serviceKey);
        if (instances != null) {
            instances.remove(instance);
        }
        notify(serviceKey);
    }

    @Override
    public void subscribe(String serviceKey, NotifyListener listener) {
        LISTENERS.computeIfAbsent(serviceKey, k -> new CopyOnWriteArrayList<>()).addIfAbsent(listener);
        listener.onInstancesChanged(serviceKey, cachedInstances(serviceKey));
    }

    @Override
    public void unsubscribe(String serviceKey, NotifyListener listener) {
        List<NotifyListener> listeners = LISTENERS.get(serviceKey);
        if (listeners != null) {
            listeners.remove(listener);
        }
    }

    @Override
    public List<ServiceInstance> cachedInstances(String serviceKey) {
        List<ServiceInstance> instances = SERVICES.get(serviceKey);
        return instances == null ? List.of() : List.copyOf(instances);
    }

    private void notify(String serviceKey) {
        List<ServiceInstance> snapshot = cachedInstances(serviceKey);
        List<NotifyListener> listeners = LISTENERS.get(serviceKey);
        if (listeners != null) {
            for (NotifyListener listener : listeners) {
                try {
                    listener.onInstancesChanged(serviceKey, snapshot);
                } catch (Throwable t) {
                    // listener bugs must not break registry state
                }
            }
        }
    }

    @Override
    public void close() {
        // static tables outlive instances by design (JVM-local mode)
    }
}
