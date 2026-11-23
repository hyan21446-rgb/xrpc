package com.xrpc.core;

import com.xrpc.api.exception.XrpcBizException;
import com.xrpc.api.exception.XrpcTimeoutException;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end over the real TCP stack (in-memory registry, two bootstraps in
 * one JVM). Covers the Phase-1 acceptance: basic call, business-exception
 * propagation, provider removal, timeout semantics.
 */
class EndToEndTest {

    interface EchoService {
        String echo(String msg);
    }

    interface RiskyService {
        String boom();

        String slow();
    }

    static class EchoServiceImpl implements EchoService {
        @Override
        public String echo(String msg) {
            return "echo: " + msg;
        }
    }

    static class RiskyServiceImpl implements RiskyService {
        @Override
        public String boom() {
            throw new IllegalStateException("boom");
        }

        @Override
        public String slow() {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "finally";
        }
    }

    private static XrpcBootstrap newBootstrap() {
        return XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
    }

    @Test
    void basicRoundTrip() throws Exception {
        try (XrpcBootstrap provider = newBootstrap();
             XrpcBootstrap consumer = newBootstrap()) {
            provider.export(EchoService.class, new EchoServiceImpl(), "", "1.0.0");
            EchoService ref = consumer.refer(EchoService.class, ReferenceConfig.create());
            assertEquals("echo: hello", ref.echo("hello"));
            assertEquals("echo: again", ref.echo("again"));
        }
    }

    @Test
    void businessExceptionPropagatesAsXrpcBizException() throws Exception {
        try (XrpcBootstrap provider = newBootstrap();
             XrpcBootstrap consumer = newBootstrap()) {
            provider.export(RiskyService.class, new RiskyServiceImpl(), "", "1.0.0");
            RiskyService ref = consumer.refer(RiskyService.class, ReferenceConfig.create());
            XrpcBizException ex = assertThrows(XrpcBizException.class, ref::boom);
            assertTrue(ex.getMessage().contains("boom"));
        }
    }

    @Test
    void timeoutRaisesXrpcTimeoutWithoutRetry() throws Exception {
        try (XrpcBootstrap provider = newBootstrap();
             XrpcBootstrap consumer = newBootstrap()) {
            provider.export(RiskyService.class, new RiskyServiceImpl(), "", "1.0.0");
            RiskyService ref = consumer.refer(RiskyService.class,
                    ReferenceConfig.create().timeoutMillis(100).retries(0));
            // slow() is NOT @XrpcIdempotent: the timeout must surface, never auto-retry
            long start = System.nanoTime();
            assertThrows(XrpcTimeoutException.class, ref::slow);
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
            assertTrue(elapsedMillis < 450, "timeout should fire near the budget, took " + elapsedMillis + "ms");
        }
    }

    @Test
    void deadProviderIsEvictedAndCallsStillSucceed() throws Exception {
        try (XrpcBootstrap providerA = newBootstrap();
             XrpcBootstrap providerB = newBootstrap();
             XrpcBootstrap consumer = newBootstrap()) {
            providerA.export(EchoService.class, new EchoServiceImpl(), "", "1.0.0");
            providerB.export(EchoService.class, new EchoServiceImpl(), "", "1.0.0");
            EchoService ref = consumer.refer(EchoService.class, ReferenceConfig.create());
            assertEquals("echo: warmup", ref.echo("warmup"));

            providerA.close();
            // in-memory registry notifies synchronously; remaining calls go to B,
            // and any in-flight race is covered by failover (network error -> retry)
            for (int i = 0; i < 10; i++) {
                assertEquals("echo: after-death-" + i, ref.echo("after-death-" + i));
            }
        }
    }
}
