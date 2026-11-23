package com.xrpc.core.consumer;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Registry;
import com.xrpc.core.snapshot.DirectorySnapshotStore;

import java.util.List;

/**
 * Consumer-side address snapshot for one serviceKey. Three modes:
 * registry-subscribed (push-updated), direct-URL (fixed single instance).
 * Every push is mirrored to a local snapshot file; when a fresh subscribe
 * fails (registry outage at boot), the snapshot is loaded so the consumer
 * degrades to "stale addresses" instead of "no addresses".
 */
public final class ServiceDirectory implements Registry.NotifyListener {

    private static final DirectorySnapshotStore SNAPSHOT_STORE = new DirectorySnapshotStore();

    private final String serviceKey;
    private final Registry registry;
    private final List<ServiceInstance> direct;
    private volatile List<ServiceInstance> instances = List.of();
    private volatile boolean restoredFromSnapshot;

    private ServiceDirectory(String serviceKey, Registry registry, List<ServiceInstance> direct) {
        this.serviceKey = serviceKey;
        this.registry = registry;
        this.direct = direct;
    }

    public static ServiceDirectory directUrl(String serviceKey, String host, int port) {
        return new ServiceDirectory(serviceKey, null, List.of(ServiceInstance.of(host, port)));
    }

    public static ServiceDirectory subscribe(Registry registry, String serviceKey) throws Exception {
        ServiceDirectory directory = new ServiceDirectory(serviceKey, registry, null);
        try {
            registry.subscribe(serviceKey, directory);
        } catch (Exception subscribeFailure) {
            List<ServiceInstance> snapshot = SNAPSHOT_STORE.load(serviceKey);
            if (snapshot == null) {
                throw subscribeFailure;
            }
            directory.instances = List.copyOf(snapshot);
            directory.restoredFromSnapshot = true;
        }
        return directory;
    }

    @Override
    public void onInstancesChanged(String serviceKey, List<ServiceInstance> instances) {
        this.instances = List.copyOf(instances);
        this.restoredFromSnapshot = false;
        SNAPSHOT_STORE.save(serviceKey, instances);
    }

    public List<ServiceInstance> instances() {
        return direct != null ? direct : instances;
    }

    /** Subscribed service key (null for direct-URL references). */
    public String serviceKey() {
        return serviceKey;
    }

    /** True when the current list came from the local snapshot (registry unavailable). */
    public boolean restoredFromSnapshot() {
        return restoredFromSnapshot;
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
