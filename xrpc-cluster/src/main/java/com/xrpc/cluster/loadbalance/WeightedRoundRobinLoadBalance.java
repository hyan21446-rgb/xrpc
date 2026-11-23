package com.xrpc.cluster.loadbalance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.invocation.Invocation;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Smooth weighted round-robin (the nginx algorithm): high-weight nodes are
 * spread evenly across the sequence instead of clustering. State is per
 * serviceKey.
 */
@SPI("weighted-roundrobin")
public class WeightedRoundRobinLoadBalance implements LoadBalance {

    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Weight>> states = new ConcurrentHashMap<>();

    @Override
    public ServiceInstance select(List<ServiceInstance> candidates, Invocation invocation) {
        ConcurrentHashMap<String, Weight> weights = states.computeIfAbsent(
                invocation.serviceKey(), k -> new ConcurrentHashMap<>());
        int total = 0;
        Weight best = null;
        for (ServiceInstance candidate : candidates) {
            int effective = Math.max(1, candidate.weight());
            Weight w = weights.computeIfAbsent(candidate.instanceId(), k -> new Weight(effective));
            // weight changes on redeploy take effect lazily
            if (w.base != effective) {
                w.base = effective;
                w.current = 0;
            }
            w.current += effective;
            total += effective;
            if (best == null || w.current > best.current) {
                best = w;
                best.instance = candidate;
            }
        }
        if (best != null) {
            best.current -= total;
            return best.instance;
        }
        return candidates.get(0);
    }

    static final class Weight {
        volatile int base;
        volatile int current;
        volatile ServiceInstance instance;

        Weight(int base) {
            this.base = base;
        }
    }
}
