package com.xrpc.test.starter;

import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.nacos.NacosDynamicConfig;
import com.xrpc.registry.nacos.NacosRegistry;
import com.xrpc.registry.zookeeper.ZookeeperRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.net.Socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real-registry smoke tests against local docker environments (see
 * infra/registry-env.yml). Each test self-disables when the corresponding
 * service is not reachable, so CI without docker stays green.
 *
 * <pre>
 * docker compose -f infra/registry-env.yml up -d
 * mvn -pl xrpc-test test -Dtest=RealRegistrySmokeTest
 * </pre>
 */
class RealRegistrySmokeTest {

    interface SmokeService {
        String ping(String msg);
    }

    static class SmokeServiceImpl implements SmokeService {
        @Override
        public String ping(String msg) {
            return "pong:" + msg;
        }
    }

    // ------------------------------------------------------------------
    // ZooKeeper (localhost:2181)
    // ------------------------------------------------------------------

    static boolean zkUp() {
        return portOpen(2181);
    }

    @Test
    @EnabledIf(value = "zkUp", disabledReason = "zookeeper not reachable on :2181 (docker compose -f infra/registry-env.yml up -d)")
    void zookeeperRealEnvEndToEnd() throws Exception {
        try (ZookeeperRegistry providerRegistry = new ZookeeperRegistry("127.0.0.1:2181");
             ZookeeperRegistry consumerRegistry = new ZookeeperRegistry("127.0.0.1:2181");
             XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), providerRegistry);
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), consumerRegistry)) {

            provider.export(SmokeService.class, new SmokeServiceImpl(), "", "1.0.0");
            SmokeService ref = consumer.refer(SmokeService.class, ReferenceConfig.create());

            assertEquals("pong:zk", ref.ping("zk"));
            assertEquals("pong:zk-again", ref.ping("zk-again"));

            // the consumer's registry view (pushed via PathChildrenCache) holds the instance
            assertTrue(consumerRegistry.cachedInstances(serviceKey()).size() >= 1,
                    "consumer should have discovered the provider via zookeeper push");
        }
    }

    // ------------------------------------------------------------------
    // Nacos (localhost:8848) + dynamic config rules
    // ------------------------------------------------------------------

    static boolean nacosUp() {
        return portOpen(8848);
    }

    @Test
    @EnabledIf(value = "nacosUp", disabledReason = "nacos not reachable on :8848 (docker compose -f infra/registry-env.yml up -d)")
    void nacosRealEnvEndToEndWithHotRule() throws Exception {
        String address = "127.0.0.1:8848";
        try (NacosRegistry providerRegistry = new NacosRegistry(address);
             NacosRegistry consumerRegistry = new NacosRegistry(address);
             NacosDynamicConfig config = new NacosDynamicConfig(address);
             XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), providerRegistry, config);
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), consumerRegistry)) {

            provider.enableRateLimit();
            provider.export(SmokeService.class, new SmokeServiceImpl(), "", "1.0.0");
            SmokeService ref = consumer.refer(SmokeService.class, ReferenceConfig.create());

            // nacos pushes asynchronously: wait for discovery convergence (eventual consistency)
            long deadline = System.currentTimeMillis() + 10_000;
            while (consumerRegistry.cachedInstances(serviceKey()).isEmpty()
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(200);
            }

            // 1) plain discovery + call over real nacos
            assertEquals("pong:nacos", ref.ping("nacos"));

            // 2) hot rule via real nacos config center: budget=2/s for this service
            config.publish(com.xrpc.api.XrpcConstants.ruleDataId("xrpc.ratelimit.", serviceKey()),
                    "xrpc", "default=2");
            Thread.sleep(1_500); // allow listener propagation

            int ok = 0;
            int limited = 0;
            for (int i = 0; i < 10; i++) {
                try {
                    ref.ping("burst-" + i);
                    ok++;
                } catch (XrpcFrameworkException e) {
                    assertTrue(e.getMessage().contains("rate limited"),
                            "unexpected rejection: " + e.getMessage());
                    limited++;
                }
            }
            assertEquals(2, ok, "nacos-published budget respected");
            assertTrue(limited >= 1, "excess calls rejected by hot rule");
        }
    }

    private static String serviceKey() {
        return SmokeService.class.getName() + ":1.0.0";
    }

    private static boolean portOpen(int port) {
        try (Socket ignored = new Socket("127.0.0.1", port)) {
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
