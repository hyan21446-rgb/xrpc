package com.xrpc.cluster.loadbalance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.invocation.Invocation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Consistent hash with 160 virtual nodes per instance; the hash key is
 * methodName + arguments, so same-argument calls stick to the same node
 * (stateful/session-affinity scenarios). The ring rebuilds only when the
 * candidate list identity changes.
 */
@SPI("consistenthash")
public class ConsistentHashLoadBalance implements LoadBalance {

    private static final int VIRTUAL_NODES = 160;

    private final ConcurrentHashMap<String, Ring> rings = new ConcurrentHashMap<>();

    @Override
    public ServiceInstance select(List<ServiceInstance> candidates, Invocation invocation) {
        Ring ring = rings.compute(invocation.serviceKey(), (k, existing) ->
                existing != null && existing.identity == candidates.hashCode() && existing.size == candidates.size()
                        ? existing
                        : new Ring(candidates));
        long hash = hash(invocation.methodName(), invocation.arguments());
        Map.Entry<Long, ServiceInstance> entry = ring.ceiling(hash);
        return entry.getValue();
    }

    private static final class Ring {
        final int identity;
        final int size;
        private final TreeMap<Long, ServiceInstance> circle = new TreeMap<>();

        Ring(List<ServiceInstance> candidates) {
            this.identity = candidates.hashCode();
            this.size = candidates.size();
            for (ServiceInstance candidate : candidates) {
                for (int i = 0; i < VIRTUAL_NODES; i++) {
                    circle.put(hash(candidate.instanceId(), new Object[]{"vn-" + i}), candidate);
                }
            }
        }

        Map.Entry<Long, ServiceInstance> ceiling(long hash) {
            Map.Entry<Long, ServiceInstance> entry = circle.ceilingEntry(hash);
            return entry != null ? entry : circle.firstEntry();
        }
    }

    /** Stable 64-bit hash (MD5-based, aligned with the classic ketama approach). */
    static long hash(String methodName, Object[] arguments) {
        StringBuilder key = new StringBuilder(methodName);
        if (arguments != null) {
            for (Object arg : arguments) {
                key.append('|').append(arg);
            }
        }
        return md5ToLong(key.toString());
    }

    private static long md5ToLong(String value) {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            byte[] digest = md5.digest(value.getBytes(StandardCharsets.UTF_8));
            long h = 0;
            for (int i = 0; i < 8; i++) {
                h = (h << 8) | (digest[i] & 0xFF);
            }
            return h;
        } catch (Exception e) {
            throw new IllegalStateException("MD5 unavailable", e);
        }
    }
}
