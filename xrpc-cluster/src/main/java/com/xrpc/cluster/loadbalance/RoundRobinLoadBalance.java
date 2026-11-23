package com.xrpc.cluster.loadbalance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.invocation.Invocation;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Round-robin per serviceKey. Lock-free via AtomicLong per key; counter growth
 * wraps harmlessly at Long.MAX_VALUE.
 */
@SPI("roundrobin")
public class RoundRobinLoadBalance implements LoadBalance {

    private final ConcurrentHashMap<String, AtomicLong> sequences = new ConcurrentHashMap<>();

    @Override
    public ServiceInstance select(List<ServiceInstance> candidates, Invocation invocation) {
        AtomicLong seq = sequences.computeIfAbsent(invocation.serviceKey(), k -> new AtomicLong());
        long index = Math.abs(seq.getAndIncrement() % candidates.size());
        return candidates.get((int) index);
    }
}
