package com.xrpc.cluster.router;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.invocation.Invocation;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Gray-release semantics of the tag router: tagged traffic prefers tagged
 * instances, untagged traffic is isolated from them, both fall back to the
 * full list when the narrowed set would be empty (no black holes).
 */
class TagRouterTest {

    private final TagRouter router = new TagRouter();

    private static ServiceInstance instance(String hostPort, Map<String, String> meta) {
        return new ServiceInstance(hostPort, hostPort.split(":")[0],
                Integer.parseInt(hostPort.split(":")[1]), meta);
    }

    private static ServiceInstance plain(String hostPort) {
        return instance(hostPort, Map.of());
    }

    private static ServiceInstance tagged(String hostPort, String tags) {
        Map<String, String> meta = new HashMap<>();
        meta.put("tags", tags);
        return instance(hostPort, meta);
    }

    private List<ServiceInstance> all() {
        return List.of(plain("10.0.0.1:20880"), plain("10.0.0.2:20880"),
                tagged("10.0.0.3:20880", "gray"));
    }

    private static Invocation withTag(String tag) {
        Map<String, String> attachments = tag == null ? Map.of() : Map.of("xrpc.tag", tag);
        return new Invocation() {
            @Override public String serviceName() { return "svc"; }
            @Override public String group() { return ""; }
            @Override public String version() { return "1.0.0"; }
            @Override public String methodName() { return "m"; }
            @Override public String[] parameterTypes() { return new String[0]; }
            @Override public Object[] arguments() { return new Object[0]; }
            @Override public Map<String, String> attachments() { return attachments; }
            @Override public String serviceKey() { return "svc:1.0.0"; }
            @Override public boolean idempotent() { return false; }
            @Override public long timeoutMillis() { return 1000; }
            @Override public int retries() { return 0; }
        };
    }

    @Test
    void taggedRequestRoutesToTaggedInstancesOnly() {
        List<ServiceInstance> routed = router.route(all(), withTag("gray"));
        assertEquals(1, routed.size());
        assertEquals("10.0.0.3:20880", routed.get(0).instanceId());
    }

    @Test
    void unknownTagFallsBackToAllInstances() {
        assertEquals(3, router.route(all(), withTag("canary")).size());
    }

    @Test
    void untaggedRequestIsIsolatedFromTaggedInstances() {
        List<ServiceInstance> routed = router.route(all(), withTag(null));
        assertEquals(2, routed.size());
        routed.forEach(i -> assertFalse(i.metadata().containsKey("tags")));
    }

    @Test
    void allTaggedUntaggedRequestFallsBack() {
        List<ServiceInstance> onlyTagged = List.of(tagged("10.0.0.3:20880", "gray"),
                tagged("10.0.0.4:20880", "gray"));
        assertEquals(2, router.route(onlyTagged, withTag(null)).size());
    }

    @Test
    void multiTagInstanceMatchesAnyOfItsTags() {
        ServiceInstance multi = tagged("10.0.0.5:20880", "gray, canary");
        List<ServiceInstance> routed = router.route(List.of(multi), withTag("canary"));
        assertTrue(routed.contains(multi));
    }
}
