package com.xrpc.cluster.router;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Router;
import com.xrpc.api.invocation.Invocation;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Ordered router composition executed between directory snapshot and load
 * balancing. Static routers (e.g. {@link TagRouter}) and parsed rule routers
 * (from dynamic config) coexist; the rule set is atomically swapped on hot
 * update.
 */
public final class RouterChain {

    private final CopyOnWriteArrayList<Router> routers = new CopyOnWriteArrayList<>();

    public RouterChain addRouter(Router router) {
        routers.addIfAbsent(router);
        return this;
    }

    /** Replace all condition rules (keeping static routers) with freshly parsed text. */
    public void applyRuleText(String ruleText) {
        routers.removeIf(r -> r instanceof ConditionRouter);
        for (Router router : parseRules(ruleText)) {
            routers.add(router);
        }
    }

    private static List<Router> parseRules(String text) {
        // one ConditionRouter per rule line keeps rules independently ordered
        List<Router> parsed = new ArrayList<>();
        String safe = text == null ? "" : text;
        for (String line : safe.split("\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            parsed.add(new ConditionRouter(trimmed));
        }
        return parsed;
    }

    public List<ServiceInstance> route(List<ServiceInstance> instances, Invocation invocation) {
        List<ServiceInstance> current = instances;
        for (Router router : routers) {
            current = router.route(current, invocation);
        }
        return current;
    }

    public int size() {
        return routers.size();
    }
}
