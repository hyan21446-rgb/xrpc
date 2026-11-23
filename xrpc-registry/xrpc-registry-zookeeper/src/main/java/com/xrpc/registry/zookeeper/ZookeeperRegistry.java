package com.xrpc.registry.zookeeper;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Registry;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.framework.recipes.cache.PathChildrenCache;
import org.apache.curator.framework.recipes.cache.PathChildrenCacheEvent;
import org.apache.curator.retry.ExponentialBackoffRetry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * ZooKeeper registry (SPI name "zookeeper"): one EPHEMERAL node per instance
 * under {@code /xrpc/{serviceKey}/{instanceId}}, JSON payload readable via
 * zkCli. Session loss removes the node automatically (crash = deregistered);
 * consumers watch the parent path and re-notify the full list on any child
 * change, so semantics match the nacos/memory implementations.
 */
@SPI("zookeeper")
public final class ZookeeperRegistry implements Registry {

    private static final Logger log = LoggerFactory.getLogger(ZookeeperRegistry.class);
    private static final String BASE_PATH = "/xrpc";

    /** Wire payload; plain JSON record so ops can read nodes with zkCli. */
    record InstancePayload(String instanceId, String host, int port, Map<String, String> metadata) {
        static InstancePayload of(ServiceInstance instance) {
            return new InstancePayload(instance.instanceId(), instance.host(), instance.port(),
                    instance.metadata());
        }

        ServiceInstance toInstance() {
            return new ServiceInstance(instanceId, host, port, metadata);
        }
    }

    private final CuratorFramework client;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ConcurrentHashMap<String, PathChildrenCache> watchers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<ServiceInstance>> latest = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ServiceInstance> registered = new ConcurrentHashMap<>();

    public ZookeeperRegistry(String connectString) {
        this.client = CuratorFrameworkFactory.builder()
                .connectString(connectString)
                .sessionTimeoutMs(30_000)
                .connectionTimeoutMs(5_000)
                .retryPolicy(new ExponentialBackoffRetry(1_000, 3))
                .build();
        client.start();
        try {
            if (!client.blockUntilConnected(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("zookeeper not reachable: " + connectString);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while connecting to zookeeper", e);
        }
    }

    @Override
    public void register(String serviceKey, ServiceInstance instance) throws Exception {
        client.create()
                .creatingParentsIfNeeded()
                .withMode(org.apache.zookeeper.CreateMode.EPHEMERAL)
                .forPath(nodePath(serviceKey, instance.instanceId()),
                        mapper.writeValueAsBytes(InstancePayload.of(instance)));
        registered.put(serviceKey, instance);
    }

    @Override
    public void unregister(String serviceKey, ServiceInstance instance) throws Exception {
        client.delete().forPath(nodePath(serviceKey, instance.instanceId()));
        registered.remove(serviceKey);
    }

    @Override
    public void subscribe(String serviceKey, NotifyListener listener) throws Exception {
        PathChildrenCache cache = new PathChildrenCache(client, servicePath(serviceKey), true);
        cache.getListenable().addListener((c, event) -> {
            if (event.getType() == PathChildrenCacheEvent.Type.CHILD_ADDED
                    || event.getType() == PathChildrenCacheEvent.Type.CHILD_REMOVED
                    || event.getType() == PathChildrenCacheEvent.Type.CHILD_UPDATED) {
                notify(serviceKey, listener, currentInstances(serviceKey, cache));
            }
        });
        cache.start(PathChildrenCache.StartMode.BUILD_INITIAL_CACHE);
        watchers.put(serviceKey, cache);
        notify(serviceKey, listener, currentInstances(serviceKey, cache));
    }

    @Override
    public void unsubscribe(String serviceKey, NotifyListener listener) throws Exception {
        PathChildrenCache cache = watchers.remove(serviceKey);
        if (cache != null) {
            cache.close();
        }
        latest.remove(serviceKey);
    }

    @Override
    public List<ServiceInstance> cachedInstances(String serviceKey) {
        return latest.getOrDefault(serviceKey, List.of());
    }

    private void notify(String serviceKey, NotifyListener listener, List<ServiceInstance> instances) {
        latest.put(serviceKey, instances);
        try {
            listener.onInstancesChanged(serviceKey, instances);
        } catch (Exception e) {
            log.warn("notify listener failed for {}: {}", serviceKey, e.getMessage());
        }
    }

    private List<ServiceInstance> currentInstances(String serviceKey, PathChildrenCache cache) {
        return cache.getCurrentData().stream()
                .map(childData -> {
                    try {
                        return mapper.readValue(
                                new String(childData.getData(), StandardCharsets.UTF_8),
                                InstancePayload.class).toInstance();
                    } catch (Exception e) {
                        log.warn("unreadable node {} skipped", childData.getPath());
                        return null;
                    }
                })
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    private static String servicePath(String serviceKey) {
        return BASE_PATH + "/" + serviceKey;
    }

    private static String nodePath(String serviceKey, String instanceId) {
        return servicePath(serviceKey) + "/" + instanceId;
    }

    @Override
    public void close() throws Exception {
        for (Map.Entry<String, ServiceInstance> entry : registered.entrySet()) {
            try {
                unregister(entry.getKey(), entry.getValue());
            } catch (Exception ignored) {
                // best effort; ephemeral nodes die with the session anyway
            }
        }
        for (PathChildrenCache cache : watchers.values()) {
            try {
                cache.close();
            } catch (Exception ignored) {
                // best effort during shutdown
            }
        }
        client.close();
    }
}
