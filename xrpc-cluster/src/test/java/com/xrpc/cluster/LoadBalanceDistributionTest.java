package com.xrpc.cluster;

import com.xrpc.api.common.ActiveCalls;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.cluster.loadbalance.ConsistentHashLoadBalance;
import com.xrpc.cluster.loadbalance.LeastActiveLoadBalance;
import com.xrpc.cluster.loadbalance.WeightedRandomLoadBalance;
import com.xrpc.cluster.loadbalance.WeightedRoundRobinLoadBalance;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoadBalanceDistributionTest {

    record TestInvocation(String key, String method, Object[] args) implements Invocation {
        @Override
        public String serviceName() {
            return "test.Service";
        }

        @Override
        public String group() {
            return "";
        }

        @Override
        public String version() {
            return "1.0.0";
        }

        @Override
        public String methodName() {
            return method;
        }

        @Override
        public String[] parameterTypes() {
            return new String[0];
        }

        @Override
        public Object[] arguments() {
            return args;
        }

        @Override
        public Map<String, String> attachments() {
            return Map.of();
        }

        @Override
        public String serviceKey() {
            return key;
        }

        @Override
        public boolean idempotent() {
            return false;
        }

        @Override
        public long timeoutMillis() {
            return 1000;
        }

        @Override
        public int retries() {
            return 0;
        }
    }

    private static ServiceInstance weighted(String id, int weight) {
        Map<String, String> meta = new HashMap<>();
        meta.put("weight", String.valueOf(weight));
        return new ServiceInstance(id, "10.0.0." + id.charAt(id.length() - 1), 20880, meta);
    }

    @Test
    void weightedRoundRobinMatchesWeights() {
        List<ServiceInstance> candidates = List.of(weighted("a", 5), weighted("b", 3), weighted("c", 2));
        WeightedRoundRobinLoadBalance lb = new WeightedRoundRobinLoadBalance();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 1000; i++) {
            String id = lb.select(candidates, new TestInvocation("wrr", "m", null)).instanceId();
            counts.merge(id, 1, Integer::sum);
        }
        assertEquals(500, counts.get("a"));
        assertEquals(300, counts.get("b"));
        assertEquals(200, counts.get("c"));
    }

    @Test
    void weightedRandomApproximatesWeights() {
        List<ServiceInstance> candidates = List.of(weighted("a", 5), weighted("b", 3), weighted("c", 2));
        WeightedRandomLoadBalance lb = new WeightedRandomLoadBalance();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 10_000; i++) {
            String id = lb.select(candidates, new TestInvocation("wr", "m", null)).instanceId();
            counts.merge(id, 1, Integer::sum);
        }
        assertTrue(Math.abs(counts.get("a") - 5000) < 300, "a=" + counts.get("a"));
        assertTrue(Math.abs(counts.get("b") - 3000) < 300, "b=" + counts.get("b"));
        assertTrue(Math.abs(counts.get("c") - 2000) < 300, "c=" + counts.get("c"));
    }

    @Test
    void leastActivePrefersIdleNode() {
        List<ServiceInstance> candidates = List.of(
                ServiceInstance.of("10.0.0.1", 1), ServiceInstance.of("10.0.0.2", 2));
        ActiveCalls.begin("10.0.0.1:1");
        try {
            LeastActiveLoadBalance lb = new LeastActiveLoadBalance();
            for (int i = 0; i < 20; i++) {
                assertEquals("10.0.0.2:2",
                        lb.select(candidates, new TestInvocation("la", "m", null)).instanceId());
            }
        } finally {
            ActiveCalls.end("10.0.0.1:1");
        }
    }

    @Test
    void consistentHashSticksSameArgumentsToSameNode() {
        List<ServiceInstance> candidates = List.of(
                ServiceInstance.of("10.0.0.1", 1), ServiceInstance.of("10.0.0.2", 2), ServiceInstance.of("10.0.0.3", 3));
        ConsistentHashLoadBalance lb = new ConsistentHashLoadBalance();
        String first = lb.select(candidates, new TestInvocation("ch", "get", new Object[]{"user-42"})).instanceId();
        for (int i = 0; i < 100; i++) {
            assertEquals(first,
                    lb.select(candidates, new TestInvocation("ch", "get", new Object[]{"user-42"})).instanceId());
        }
        // different keys distribute across the ring
        Map<String, Integer> spread = new HashMap<>();
        for (int u = 0; u < 300; u++) {
            String id = lb.select(candidates, new TestInvocation("ch", "get", new Object[]{"user-" + u})).instanceId();
            spread.merge(id, 1, Integer::sum);
        }
        assertTrue(spread.size() >= 2, "expected spread across nodes, got " + spread);
        assertTrue(spread.values().stream().mapToInt(i -> i).sum() == 300);
    }
}
