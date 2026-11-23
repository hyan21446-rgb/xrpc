package com.xrpc.cluster;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.cluster.router.ConditionRouter;
import com.xrpc.cluster.router.RouterChain;
import com.xrpc.cluster.router.TagRouter;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouterTest {

    private static final class FixedInvocation implements Invocation {
        private final String method;
        private final Object[] args;
        private final Map<String, String> attachments;

        FixedInvocation(String method, Object[] args, Map<String, String> attachments) {
            this.method = method;
            this.args = args;
            this.attachments = attachments == null ? Map.of() : attachments;
        }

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
            return attachments;
        }

        @Override
        public String serviceKey() {
            return "test.Service:1.0.0";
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

    private static ServiceInstance inst(String host, int port) {
        return new ServiceInstance(host + ":" + port, host, port, Map.of());
    }

    private static ServiceInstance tagged(String host, int port, String tags) {
        Map<String, String> meta = new HashMap<>();
        meta.put(TagRouter.TAGS_META_KEY, tags);
        return new ServiceInstance(host + ":" + port, host, port, meta);
    }

    @Test
    void portWhitelistKeepsOnlyListed() {
        ConditionRouter router = new ConditionRouter("=> port=20881,20882");
        List<ServiceInstance> routed = router.route(
                List.of(inst("h1", 20880), inst("h2", 20881), inst("h3", 20882)),
                new FixedInvocation("m", null, null));
        assertEquals(List.of("h2", "h3"), routed.stream().map(ServiceInstance::host).toList());
    }

    @Test
    void hostBlacklistDropsListed() {
        ConditionRouter router = new ConditionRouter("=> host!=10.0.0.9");
        List<ServiceInstance> routed = router.route(
                List.of(inst("10.0.0.9", 1), inst("10.0.0.1", 1)),
                new FixedInvocation("m", null, null));
        assertEquals(List.of("10.0.0.1"), routed.stream().map(ServiceInstance::host).toList());
    }

    @Test
    void methodAndArgConditionsGateTheThenClause() {
        ConditionRouter router = new ConditionRouter(
                "method=vip&args0=gold => port=20890");
        // non-matching method: no narrowing
        assertEquals(2, router.route(
                List.of(inst("a", 1), inst("b", 2)),
                new FixedInvocation("normal", new Object[]{"gold"}, null)).size());
        // matching method but wrong arg: no narrowing
        assertEquals(2, router.route(
                List.of(inst("a", 1), inst("b", 2)),
                new FixedInvocation("vip", new Object[]{"silver"}, null)).size());
        // both match: narrowed
        List<ServiceInstance> routed = router.route(
                List.of(inst("a", 20880), inst("b", 20890)),
                new FixedInvocation("vip", new Object[]{"gold"}, null));
        assertEquals(List.of("b"), routed.stream().map(ServiceInstance::host).toList());
    }

    @Test
    void multipleRulesComposeInOrder() {
        ConditionRouter router = new ConditionRouter("=> host=h1,h2\n=> host!=h2");
        List<ServiceInstance> routed = router.route(
                List.of(inst("h1", 1), inst("h2", 1), inst("h3", 1)),
                new FixedInvocation("m", null, null));
        assertEquals(List.of("h1"), routed.stream().map(ServiceInstance::host).toList());
    }

    @Test
    void malformedRuleFailsFast() {
        assertThrows(IllegalArgumentException.class, () -> new ConditionRouter("port => 20880"));
        assertThrows(IllegalArgumentException.class, () -> new ConditionRouter("=> zone=x"));
        assertThrows(IllegalArgumentException.class, () -> new ConditionRouter("foo=1 => port=1"));
    }

    @Test
    void taggedRequestPrefersTaggedInstances() {
        TagRouter router = new TagRouter();
        List<ServiceInstance> instances = List.of(
                inst("plain1", 1), tagged("gray1", 2, "gray"), inst("plain2", 3));
        Map<String, String> attachments = new HashMap<>();
        attachments.put("xrpc.tag", "gray");
        List<ServiceInstance> routed = router.route(instances, new FixedInvocation("m", null, attachments));
        assertEquals(List.of("gray1"), routed.stream().map(ServiceInstance::host).toList());
    }

    @Test
    void untaggedRequestExcludesReservedInstances() {
        TagRouter router = new TagRouter();
        List<ServiceInstance> instances = List.of(
                inst("plain1", 1), tagged("gray1", 2, "gray"), inst("plain2", 3));
        List<ServiceInstance> routed = router.route(instances, new FixedInvocation("m", null, null));
        assertEquals(List.of("plain1", "plain2"),
                routed.stream().map(ServiceInstance::host).collect(Collectors.toList()));
    }

    @Test
    void tagFallbackNeverBlackHoles() {
        TagRouter router = new TagRouter();
        // request for a tag nobody serves: fall back to everything
        List<ServiceInstance> instances = List.of(inst("plain1", 1), inst("plain2", 2));
        Map<String, String> attachments = new HashMap<>();
        attachments.put("xrpc.tag", "missing");
        assertEquals(2, router.route(instances, new FixedInvocation("m", null, attachments)).size());

        // all instances reserved and no tag requested: fall back to everything
        List<ServiceInstance> allTagged = List.of(tagged("g1", 1, "gray"));
        assertEquals(1, router.route(allTagged, new FixedInvocation("m", null, null)).size());
    }

    @Test
    void chainAppliesStaticAndHotRulesTogether() {
        RouterChain chain = new RouterChain();
        chain.addRouter(new TagRouter());
        chain.applyRuleText("=> host!=h3");

        List<ServiceInstance> instances = List.of(
                inst("h1", 1), inst("h3", 3), tagged("hgray", 2, "gray"));
        // untagged: tag router reserves hgray; rule router drops h3
        List<ServiceInstance> routed = chain.route(instances, new FixedInvocation("m", null, null));
        assertEquals(List.of("h1"), routed.stream().map(ServiceInstance::host).toList());

        // hot update replaces rules, static tag router survives
        chain.applyRuleText("=> host=hgray");
        Map<String, String> attachments = new HashMap<>();
        attachments.put("xrpc.tag", "gray");
        List<ServiceInstance> routed2 = chain.route(instances, new FixedInvocation("m", null, attachments));
        assertTrue(routed2.stream().allMatch(i -> i.host().equals("hgray")));
    }
}
