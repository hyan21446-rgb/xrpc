package com.xrpc.cluster.loadbalance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ActiveCalls;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.invocation.Invocation;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Least-active: prefer the node with the fewest in-flight calls (fast nodes
 * drain quicker and attract more traffic). Ties break randomly. The kernel
 * maintains the counters around each node invocation.
 */
@SPI("leastactive")
public class LeastActiveLoadBalance implements LoadBalance {

    @Override
    public ServiceInstance select(List<ServiceInstance> candidates, Invocation invocation) {
        ServiceInstance best = null;
        long bestActive = Long.MAX_VALUE;
        int ties = 0;
        for (ServiceInstance candidate : candidates) {
            long active = ActiveCalls.active(candidate.instanceId());
            if (active < bestActive) {
                bestActive = active;
                best = candidate;
                ties = 1;
            } else if (active == bestActive && best != null) {
                ties++;
                if (ThreadLocalRandom.current().nextInt(ties) == 0) {
                    best = candidate;
                }
            }
        }
        return best;
    }
}
