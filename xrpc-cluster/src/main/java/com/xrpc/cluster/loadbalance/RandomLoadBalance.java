package com.xrpc.cluster.loadbalance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.invocation.Invocation;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Uniform random pick - the default. Random converges to even distribution
 * without shared mutable state, which matters under virtual threads.
 */
@SPI("random")
public class RandomLoadBalance implements LoadBalance {

    @Override
    public ServiceInstance select(List<ServiceInstance> candidates, Invocation invocation) {
        return candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
    }
}
