package com.xrpc.registry.zookeeper;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Registry;
import org.apache.curator.test.TestingServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZookeeperRegistryTest {

    private static TestingServer zk;

    @BeforeAll
    static void startZk() throws Exception {
        zk = new TestingServer();
        zk.start();
    }

    @AfterAll
    static void stopZk() throws Exception {
        zk.close();
    }

    @Test
    void registerSubscribeUnregisterLifecycle() throws Exception {
        String serviceKey = "com.acme.ZkTestService:1.0.0";
        ServiceInstance instance = new ServiceInstance("i-1", "10.0.0.1", 20880,
                Map.of("tags", "gray"));

        try (ZookeeperRegistry providerSide = new ZookeeperRegistry(zk.getConnectString());
             ZookeeperRegistry consumerSide = new ZookeeperRegistry(zk.getConnectString())) {

            // register -> subscriber sees the instance (initial build notify)
            providerSide.register(serviceKey, instance);

            List<List<ServiceInstance>> pushes = new CopyOnWriteArrayList<>();
            consumerSide.subscribe(serviceKey, (key, instances) -> pushes.add(instances));

            assertEquals(1, consumerSide.cachedInstances(serviceKey).size());
            assertEquals("i-1", consumerSide.cachedInstances(serviceKey).get(0).instanceId());
            assertEquals("gray", consumerSide.cachedInstances(serviceKey).get(0).metadata().get("tags"));

            // unregister -> watcher pushes the shrunk list
            providerSide.unregister(serviceKey, instance);
            awaitRemoved(consumerSide, serviceKey);
            assertTrue(consumerSide.cachedInstances(serviceKey).isEmpty());
            assertTrue(pushes.size() >= 2, "expected initial + removal pushes, got " + pushes.size());
        }
    }

    @Test
    void sessionLossEvictsInstanceLikeACrash() throws Exception {
        String serviceKey = "com.acme.ZkCrashService:1.0.0";
        ServiceInstance instance = ServiceInstance.of("10.0.0.2", 20881);

        // provider registry on its own client: closing it simulates crash
        // (ephemeral node dies with the session, no unregister call)
        ZookeeperRegistry providerSide = new ZookeeperRegistry(zk.getConnectString());
        try (ZookeeperRegistry consumerSide = new ZookeeperRegistry(zk.getConnectString())) {
            providerSide.register(serviceKey, instance);
            AtomicReference<List<ServiceInstance>> current = new AtomicReference<>(List.of());
            consumerSide.subscribe(serviceKey, (key, instances) -> current.set(instances));
            assertEquals(1, current.get().size());

            providerSide.close(); // session gone -> ephemeral node deleted by zk
            awaitEmpty(current);
            assertTrue(current.get().isEmpty(), "crashed instance must be evicted");
        }
    }

    /** Poll-based wait: no extra test dependency needed. */
    private static void awaitRemoved(ZookeeperRegistry registry, String serviceKey)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (!registry.cachedInstances(serviceKey).isEmpty()
                && System.currentTimeMillis() < deadline) {
            TimeUnit.MILLISECONDS.sleep(100);
        }
    }

    private static void awaitEmpty(AtomicReference<List<ServiceInstance>> ref)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000; // session timeout is 30s
        while (!ref.get().isEmpty() && System.currentTimeMillis() < deadline) {
            TimeUnit.MILLISECONDS.sleep(200);
        }
    }
}
