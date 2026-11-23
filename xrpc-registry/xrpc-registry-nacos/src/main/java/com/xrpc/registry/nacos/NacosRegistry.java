package com.xrpc.registry.nacos;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.listener.EventListener;
import com.alibaba.nacos.api.naming.listener.NamingEvent;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Registry;

import java.util.List;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Nacos-backed registry. Registers ephemeral instances (auto-expired when the
 * process dies - the "temporary node + heartbeat" requirement), pushes instance
 * changes to subscribers, and answers cached lookups from the local snapshot.
 */
public class NacosRegistry implements Registry {

    private final NamingService naming;
    private final ConcurrentHashMap<String, List<ServiceInstance>> snapshots = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<NotifyListener>> listeners = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, EventListener> nacosListeners = new ConcurrentHashMap<>();
    private volatile String lastServerAddress;

    public NacosRegistry(String serverAddress) throws NacosException {
        this.lastServerAddress = serverAddress;
        Properties props = new Properties();
        props.setProperty(PropertyKeyConst.SERVER_ADDR, serverAddress);
        this.naming = NacosFactory.createNamingService(props);
    }

    @Override
    public void register(String serviceKey, ServiceInstance instance) throws Exception {
        Instance nacos = new Instance();
        nacos.setIp(instance.host());
        nacos.setPort(instance.port());
        nacos.setEphemeral(true);
        nacos.setWeight(instance.weight());
        nacos.getMetadata().putAll(instance.metadata());
        naming.registerInstance(serviceKey, nacos);
    }

    @Override
    public void unregister(String serviceKey, ServiceInstance instance) throws Exception {
        naming.deregisterInstance(serviceKey, instance.host(), instance.port());
    }

    @Override
    public void subscribe(String serviceKey, NotifyListener listener) throws Exception {
        CopyOnWriteArrayList<NotifyListener> list =
                listeners.computeIfAbsent(serviceKey, k -> new CopyOnWriteArrayList<>());
        list.addIfAbsent(listener);
        if (nacosListeners.computeIfAbsent(serviceKey, k -> {
            EventListener nacosListener = event -> {
                if (event instanceof NamingEvent namingEvent) {
                    push(serviceKey, namingEvent.getInstances());
                }
            };
            try {
                naming.subscribe(serviceKey, nacosListener);
            } catch (NacosException e) {
                throw new IllegalStateException("nacos subscribe failed for " + serviceKey, e);
            }
            return nacosListener;
        }) != null) {
            push(serviceKey, naming.getAllInstances(serviceKey));
        }
    }

    private void push(String serviceKey, List<Instance> instances) {
        List<ServiceInstance> snapshot = instances.stream()
                .filter(Instance::isHealthy)
                .map(i -> new ServiceInstance(i.getIp() + ":" + i.getPort(), i.getIp(), i.getPort(), i.getMetadata()))
                .toList();
        snapshots.put(serviceKey, snapshot);
        List<NotifyListener> list = listeners.get(serviceKey);
        if (list != null) {
            for (NotifyListener listener : list) {
                try {
                    listener.onInstancesChanged(serviceKey, snapshot);
                } catch (Throwable t) {
                    // subscriber bugs must not break the push loop
                }
            }
        }
    }

    @Override
    public void unsubscribe(String serviceKey, NotifyListener listener) throws Exception {
        List<NotifyListener> list = listeners.get(serviceKey);
        if (list != null) {
            list.remove(listener);
        }
        EventListener nacosListener = nacosListeners.get(serviceKey);
        if (nacosListener != null) {
            naming.unsubscribe(serviceKey, nacosListener);
        }
    }

    @Override
    public List<ServiceInstance> cachedInstances(String serviceKey) {
        List<ServiceInstance> snapshot = snapshots.get(serviceKey);
        return snapshot == null ? List.of() : snapshot;
    }

    @Override
    public void close() throws Exception {
        for (var entry : nacosListeners.entrySet()) {
            try {
                naming.unsubscribe(entry.getKey(), entry.getValue());
            } catch (NacosException ignored) {
                // best effort during shutdown
            }
        }
        naming.shutDown();
    }
}
