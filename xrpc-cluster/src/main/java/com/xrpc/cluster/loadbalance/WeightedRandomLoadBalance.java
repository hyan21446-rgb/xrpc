package com.xrpc.cluster.loadbalance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.invocation.Invocation;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Weighted random: cumulative-weight interval pick. Distribution matches
 * weights statistically without shared state.
 */
@SPI("weighted-random")
public class WeightedRandomLoadBalance implements LoadBalance {

    @Override
    public ServiceInstance select(List<ServiceInstance> candidates, Invocation invocation) {
        int total = 0;
        for (ServiceInstance candidate : candidates) {
            total += Math.max(1, candidate.weight());
        }
        int dart = ThreadLocalRandom.current().nextInt(total);
        int cumulative = 0;
        for (ServiceInstance candidate : candidates) {
            cumulative += Math.max(1, candidate.weight());
            if (dart < cumulative) {
                return candidate;
            }
        }
        return candidates.get(candidates.size() - 1);
    }
}
