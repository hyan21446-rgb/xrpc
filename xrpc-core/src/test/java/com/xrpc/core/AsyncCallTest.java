package com.xrpc.core;

import com.xrpc.api.exception.XrpcBizException;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Async API: CompletableFuture return types over the unchanged governance chain. */
class AsyncCallTest {

    interface AsyncService {
        CompletableFuture<String> slow(String msg);

        CompletableFuture<String> boom(String msg);
    }

    static class AsyncServiceImpl implements AsyncService {
        @Override
        public CompletableFuture<String> slow(String msg) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "async:" + msg;
            });
        }

        @Override
        public CompletableFuture<String> boom(String msg) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("async-boom:" + msg));
        }
    }

    @Test
    void futureResolvesToTheValue() throws Exception {
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            provider.export(AsyncService.class, new AsyncServiceImpl(), "", "1.0.0");
            AsyncService ref = consumer.refer(AsyncService.class, ReferenceConfig.create());
            assertEquals("async:hello", ref.slow("hello").get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void futureCarriesTypedBusinessException() throws Exception {
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            provider.export(AsyncService.class, new AsyncServiceImpl(), "", "1.0.0");
            AsyncService ref = consumer.refer(AsyncService.class, ReferenceConfig.create());
            ExecutionException ex = assertThrows(ExecutionException.class,
                    () -> ref.boom("x").get(5, TimeUnit.SECONDS));
            assertInstanceOf(XrpcBizException.class, ex.getCause());
            assertTrue(ex.getCause().getMessage().contains("async-boom:x"));
        }
    }

    @Test
    void concurrentFuturesDoNotSerialize() throws Exception {
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            provider.export(AsyncService.class, new AsyncServiceImpl(), "", "1.0.0");
            AsyncService ref = consumer.refer(AsyncService.class, ReferenceConfig.create());
            long start = System.nanoTime();
            CompletableFuture<?>[] futures = new CompletableFuture<?>[10];
            for (int i = 0; i < futures.length; i++) {
                futures[i] = ref.slow("c" + i);
            }
            CompletableFuture.allOf(futures).get(10, TimeUnit.SECONDS);
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertTrue(elapsedMs < 800, "10 × 100ms calls took " + elapsedMs + "ms (serialized?)");
        }
    }
}
