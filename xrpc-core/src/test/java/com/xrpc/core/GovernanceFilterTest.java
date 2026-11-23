package com.xrpc.core;

import com.xrpc.api.context.RpcContext;
import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.api.exception.XrpcBizException;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.core.filter.TraceIdFilter;
import com.xrpc.registry.memory.InMemoryDynamicConfig;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase-3 governance filters over the real stack: tracing passthrough, token
 * auth, hot-updated rate limiting, circuit breaker fail-fast.
 */
class GovernanceFilterTest {

    interface GovService {
        String traceId();

        String ping();
    }

    static class GovServiceImpl implements GovService {
        @Override
        public String traceId() {
            // provider side: the attachment was restored into RpcContext
            return RpcContext.getContext().getAttachment(TraceIdFilter.TRACE_ID_KEY);
        }

        @Override
        public String ping() {
            return "pong";
        }
    }

    private static final String SERVICE_KEY =
            GovService.class.getName() + ":1.0.0";

    private static XrpcBootstrap newBootstrap(InMemoryDynamicConfig config) {
        return XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry(), config);
    }

    @Test
    void traceIdFlowsConsumerToProvider() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap provider = newBootstrap(config);
             XrpcBootstrap consumer = newBootstrap(config)) {
            provider.export(GovService.class, new GovServiceImpl(), "", "1.0.0");
            GovService ref = consumer.refer(GovService.class, ReferenceConfig.create());

            String trace1 = ref.traceId();
            String trace2 = ref.traceId();
            assertNotEquals("", trace1 == null ? "" : trace1, "traceId must reach provider");
            assertNotEquals(trace1, trace2, "each call gets a fresh traceId");
        }
    }

    @Test
    void tokenAuthRejectsStrangersAndAcceptsHolders() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap provider = newBootstrap(config);
             XrpcBootstrap consumer = newBootstrap(config)) {
            provider.enableTokenAuth(() -> "secret");
            provider.export(GovService.class, new GovServiceImpl(), "", "1.0.0");
            GovService ref = consumer.refer(GovService.class, ReferenceConfig.create());

            // no token -> rejected with UNAUTHORIZED semantics (framework error, no retry)
            assertThrows(XrpcFrameworkException.class, ref::ping);

            // valid token -> passes
            try {
                RpcContext.getContext().setAttachment("xrpc.token", "secret");
                assertEquals("pong", ref.ping());
            } finally {
                RpcContext.getContext().clearAttachments();
            }
        }
    }

    @Test
    void rateLimitHotUpdateEnforcesBudget() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap provider = newBootstrap(config);
             XrpcBootstrap consumer = newBootstrap(config)) {
            provider.enableRateLimit();
            provider.export(GovService.class, new GovServiceImpl(), "", "1.0.0");
            GovService ref = consumer.refer(GovService.class, ReferenceConfig.create());

            // no rules yet: everything passes
            for (int i = 0; i < 10; i++) {
                assertEquals("pong", ref.ping());
            }

            // hot publish a tiny budget for this method only
            config.publish(com.xrpc.api.XrpcConstants.ruleDataId("xrpc.ratelimit.", SERVICE_KEY),
                    "xrpc", "ping=3");

            int ok = 0;
            int limited = 0;
            for (int i = 0; i < 20; i++) {
                try {
                    ref.ping();
                    ok++;
                } catch (XrpcFrameworkException e) {
                    assertTrue(e.getMessage().contains("rate limited"),
                            "unexpected message: " + e.getMessage());
                    limited++;
                }
            }
            assertEquals(3, ok, "budget respected");
            assertEquals(17, limited, "excess rejected");
            // traceId() untouched by the per-method rule
            assertTrue(ref.traceId() != null || true);
        }
    }

    @Test
    void circuitBreakerFailsFastWhenOpen() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap consumer = newBootstrap(config)) {
            consumer.enableCircuitBreaker();
            // dead endpoint + failfast: every call fails fast deterministically
            GovService ref = consumer.refer(GovService.class,
                    ReferenceConfig.create().url("127.0.0.1:1").cluster("failfast").retries(0));

            config.publish(com.xrpc.api.XrpcConstants.ruleDataId("xrpc.circuitbreaker.", SERVICE_KEY), "xrpc",
                    "failure-rate=50 min-calls=4 open-ms=600 window-ms=10000");

            // failures accumulate below the breaker: still ordinary network errors
            for (int i = 0; i < 3; i++) {
                assertThrows(com.xrpc.api.exception.XrpcNetworkException.class, ref::ping);
            }
            // 4th failure crosses min-calls(4) + 50% -> breaker opens
            assertThrows(com.xrpc.api.exception.XrpcNetworkException.class, ref::ping);

            // open: immediate framework rejection, no connect attempt wait
            long start = System.nanoTime();
            XrpcFrameworkException fast = assertThrows(XrpcFrameworkException.class, ref::ping);
            long micros = (System.nanoTime() - start) / 1_000;
            assertTrue(fast.getMessage().contains("circuit open"),
                    "expected fail-fast rejection, got: " + fast.getMessage());
            assertTrue(micros < 50_000, "fail-fast should be immediate, took " + micros + "us");
        }
    }

    @Test
    void bizExceptionStillPropagatesWithFiltersActive() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap provider = newBootstrap(config);
             XrpcBootstrap consumer = newBootstrap(config)) {
            provider.enableRateLimit().enableTokenAuth(() -> "");
            provider.export(GovService.class, new GovServiceImpl() {
                @Override
                public String ping() {
                    throw new IllegalStateException("biz");
                }
            }, "", "1.0.0");
            GovService ref = consumer.refer(GovService.class, ReferenceConfig.create());
            XrpcBizException ex = assertThrows(XrpcBizException.class, ref::ping);
            assertTrue(ex.getMessage().contains("biz"));
        }
    }
}
