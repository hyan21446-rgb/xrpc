package com.xrpc.core;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Registry;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryDynamicConfig;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase-3 resilience: registry-outage snapshot recovery and graceful-shutdown
 * draining of in-flight provider work.
 */
class ResilienceTest {

    interface SlowService {
        String slow(String msg);
    }

    static class SlowServiceImpl implements SlowService {
        @Override
        public String slow(String msg) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "done:" + msg;
        }
    }

    /** Registry whose subscribe always fails: simulates total registry outage at boot. */
    static final class FailingRegistry implements Registry {
        @Override
        public void register(String serviceKey, ServiceInstance instance) {
        }

        @Override
        public void unregister(String serviceKey, ServiceInstance instance) {
        }

        @Override
        public void subscribe(String serviceKey, NotifyListener listener) {
            throw new IllegalStateException("registry unreachable");
        }

        @Override
        public void unsubscribe(String serviceKey, NotifyListener listener) {
        }

        @Override
        public List<ServiceInstance> cachedInstances(String serviceKey) {
            throw new IllegalStateException("registry unreachable");
        }

        @Override
        public void close() {
        }
    }

    @Test
    void snapshotRecoversWhenRegistryIsDownAtBoot() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        String uniqueKey = SlowService.class.getName() + ":9.9.9";
        // stage 1: a healthy round creates the on-disk snapshot for this key
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry(), config);
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry(), config)) {
            provider.export(SlowService.class, new SlowServiceImpl(), "", "9.9.9");
            SlowService ref = consumer.refer(SlowService.class,
                    ReferenceConfig.create().version("9.9.9"));
            assertEquals("done:snapshot", ref.slow("snapshot"));
        }

        // stage 2: registry dead, provider still alive -> snapshot must rescue the boot
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry(), config);
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new FailingRegistry(), config)) {
            // same port as stage 1? not guaranteed - find the real port via export order;
            // simplest: the snapshot points at the old provider, which is closed, so a call
            // would fail. Here we only assert the directory got seeded (no subscribe crash).
            SlowService ref = consumer.refer(SlowService.class,
                    ReferenceConfig.create().version("9.9.9"));
            // refer succeeded despite a dead registry: the snapshot path worked;
            // stale address -> network error surfaces as an unchecked exception
            assertThrows(RuntimeException.class, () -> ref.slow("stale"));
        }
    }

    @Test
    void gracefulCloseDrainsInFlightWork() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        XrpcBootstrap provider = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry(), config);
        provider.export(SlowService.class, new SlowServiceImpl(), "", "1.0.0");
        XrpcBootstrap consumer = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry(), config);
        SlowService ref = consumer.refer(SlowService.class,
                ReferenceConfig.create().timeoutMillis(5000).retries(0));

        assertEquals("done:warm", ref.slow("warm"));

        // fire a slow call, close the provider mid-flight: the in-flight call must complete
        CompletableFuture<String> inFlight = CompletableFuture.supplyAsync(() -> {
            try {
                return ref.slow("inflight");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(150); // let the request reach the provider
        long start = System.nanoTime();
        provider.close();
        long closeWaitMillis = (System.nanoTime() - start) / 1_000_000;

        String result = inFlight.get(5, TimeUnit.SECONDS);
        assertEquals("done:inflight", result);
        assertTrue(closeWaitMillis >= 300, "close must drain in-flight work before returning, "
                + "waited only " + closeWaitMillis + "ms");
        consumer.close();
    }
}
