package com.xrpc.api.common;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-flight call accounting per instance. The kernel increments around each
 * node invocation (begin/end); {@code LeastActiveLoadBalance} reads it.
 * Counters clamp at zero and entries live for the process lifetime.
 */
public final class ActiveCalls {

    private static final ConcurrentHashMap<String, AtomicLong> COUNTERS = new ConcurrentHashMap<>();

    private ActiveCalls() {
    }

    public static void begin(String instanceId) {
        counter(instanceId).incrementAndGet();
    }

    public static void end(String instanceId) {
        long v = counter(instanceId).decrementAndGet();
        if (v < 0) {
            counter(instanceId).compareAndSet(v, 0);
        }
    }

    public static long active(String instanceId) {
        AtomicLong counter = COUNTERS.get(instanceId);
        return counter == null ? 0 : Math.max(0, counter.get());
    }

    private static AtomicLong counter(String instanceId) {
        return COUNTERS.computeIfAbsent(instanceId, k -> new AtomicLong());
    }
}
