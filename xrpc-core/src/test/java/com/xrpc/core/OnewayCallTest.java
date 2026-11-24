package com.xrpc.core;

import com.xrpc.api.annotation.XrpcMethod;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fire-and-forget: return immediately, no response frame, provider still executes. */
class OnewayCallTest {

    interface AuditService {
        @XrpcMethod(oneway = true)
        void record(String event);
    }

    static class AuditServiceImpl implements AuditService {
        static final CountDownLatch DONE = new CountDownLatch(2);
        static final AtomicReference<String> LAST = new AtomicReference<>();

        @Override
        public void record(String event) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            LAST.set(event);
            DONE.countDown();
        }
    }

    interface BadService {
        @XrpcMethod(oneway = true)
        String notVoid(String msg);
    }

    static class BadServiceImpl implements BadService {
        @Override
        public String notVoid(String msg) {
            return msg;
        }
    }

    @Test
    void onewayReturnsBeforeProviderCompletes() throws Exception {
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            provider.export(AuditService.class, new AuditServiceImpl(), "", "1.0.0");
            AuditService ref = consumer.refer(AuditService.class, ReferenceConfig.create());
            ref.record("warmup");                 // establish the pooled channel
            Thread.sleep(250);
            long start = System.nanoTime();
            ref.record("evt-1");
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertTrue(elapsedMs < 150, "oneway call blocked " + elapsedMs + "ms");
            assertTrue(AuditServiceImpl.DONE.await(3, TimeUnit.SECONDS));
            assertEquals("evt-1", AuditServiceImpl.LAST.get());
        }
    }

    @Test
    void onewayMethodMustBeVoid() throws Exception {
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> provider.export(BadService.class, new BadServiceImpl(), "", "1.0.0"));
            assertTrue(ex.getMessage().contains("must return void"));
        }
    }
}
