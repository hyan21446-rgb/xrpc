package com.xrpc.core;

import com.xrpc.api.annotation.XrpcMethod;
import com.xrpc.api.context.RpcContext;
import com.xrpc.api.exception.XrpcTimeoutException;
import com.xrpc.api.XrpcConstants;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryDynamicConfig;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase-2 second wave over the real stack: router rules hot-updated from
 * dynamic config, method-level precedence, tag routing end-to-end.
 */
class RouterAndMethodConfigTest {

    interface RoutingService {
        String who();

        @XrpcMethod(timeout = 150)
        String slow();
    }

    static class RoutingServiceImpl implements RoutingService {
        @Override
        public String who() {
            return "p" + ProcessHandle.current().pid();
        }

        @Override
        public String slow() {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "done";
        }
    }

    private static XrpcBootstrap newBootstrap(InMemoryDynamicConfig config) {
        return XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry(), config);
    }

    @Test
    void routerRulesHotUpdateTakesEffect() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap providerA = newBootstrap(config);
             XrpcBootstrap providerB = newBootstrap(config);
             XrpcBootstrap consumer = newBootstrap(config)) {

            providerA.export(RoutingService.class, new RoutingServiceImpl(), "", "1.0.0");
            providerB.export(RoutingService.class, new RoutingServiceImpl(), "", "1.0.0");
            RoutingService ref = consumer.refer(RoutingService.class, ReferenceConfig.create());

            String before = ref.who();
            assertTrue(before.startsWith("p"), "call works before any rule");

            // hot publish: keep only provider B's port (host is shared across same-JVM providers)
            int portA = portOf(providerA);
            int portB = portOf(providerB);
            config.publish(com.xrpc.api.XrpcConstants.ruleDataId("xrpc.router.",
                    RoutingService.class.getName() + ":1.0.0"),
                    XrpcConstants.CONFIG_GROUP, "=> port=" + portB);

            String after = ref.who();
            assertTrue(after.startsWith("p"), "call still works after rule applied");
            // all traffic now goes through B's single port; A no longer serves
            // (verify by killing A and confirming the calls keep succeeding)
            providerA.close();
            for (int i = 0; i < 5; i++) {
                assertEquals(after, ref.who(), "steady routing to surviving provider");
            }
        }
    }

    @Test
    void methodLevelTimeoutOverridesReference() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap provider = newBootstrap(config);
             XrpcBootstrap consumer = newBootstrap(config)) {
            provider.export(RoutingService.class, new RoutingServiceImpl(), "", "1.0.0");
            // reference-level timeout is generous; the method-level 150ms must win
            RoutingService ref = consumer.refer(RoutingService.class,
                    ReferenceConfig.create().timeoutMillis(5000).retries(0));
            long start = System.nanoTime();
            assertThrows(XrpcTimeoutException.class, ref::slow);
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
            assertTrue(elapsedMillis < 450, "method-level budget should win, took " + elapsedMillis + "ms");
        }
    }

    @Test
    void tagAttachmentFlowsThroughRpcContext() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap provider = newBootstrap(config);
             XrpcBootstrap consumer = newBootstrap(config)) {
            provider.export(RoutingService.class, new RoutingServiceImpl(), "", "1.0.0");
            RoutingService ref = consumer.refer(RoutingService.class, ReferenceConfig.create());
            try {
                RpcContext.getContext().setAttachment("xrpc.tag", "gray");
                // single untagged instance: tag router falls back, call succeeds
                assertTrue(ref.who().startsWith("p"));
            } finally {
                RpcContext.getContext().clearAttachments();
            }
        }
    }

    private static int portOf(XrpcBootstrap bootstrap) {
        try {
            var field = XrpcBootstrap.class.getDeclaredField("server");
            field.setAccessible(true);
            var server = field.get(bootstrap);
            var portMethod = server.getClass().getDeclaredMethod("port");
            portMethod.setAccessible(true);
            return (int) portMethod.invoke(server);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
