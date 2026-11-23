package com.xrpc.admin.metrics;

import com.xrpc.admin.inspector.RegistryInspector.InstanceView;
import com.xrpc.admin.probe.InstanceProbe;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Samples per-instance /metrics every 5s, derives QPS from counter deltas,
 * and keeps a 5-minute ring per service for the console trend sparklines.
 * Provider-side rows only (that is where the story is); one process, in-memory.
 */
@Component
public class MetricsSampler {

    private static final int HISTORY = 60;

    private final InstanceProbe probe;
    private final com.xrpc.admin.inspector.RegistryInspector inspector;

    /** instanceId -> (metricKey -> last count + last sample time). */
    private final Map<String, Map<String, double[]>> lastCounts = new ConcurrentHashMap<>();
    /** serviceKey -> ring of samples (qps, meanMs, errQps). */
    private final Map<String, Deque<double[]>> history = new ConcurrentHashMap<>();
    private volatile Map<String, double[]> latest = Map.of();

    public MetricsSampler(InstanceProbe probe,
                          com.xrpc.admin.inspector.RegistryInspector inspector) {
        this.probe = probe;
        this.inspector = inspector;
    }

    @Scheduled(fixedDelay = 5000)
    public void sample() {
        long now = System.currentTimeMillis();
        Map<String, double[]> qpsByService = new LinkedHashMap<>();     // service -> [qps, meanMsWeighted, errQps]
        Map<String, double[]> callsByService = new LinkedHashMap<>();   // service -> [okCalls, errCalls, rtSum, rtCount]
        for (var service : inspector.listServices()) {
            for (InstanceView instance : service.instances()) {
                if (instance.adminPort() == 0) {
                    continue;
                }
                Map<String, double[]> last = lastCounts
                        .computeIfAbsent(instance.instanceId(), k -> new ConcurrentHashMap<>());
                for (Map<String, Object> row : probe.metrics(instance)) {
                    if (!"provider".equals(row.get("side"))) {
                        continue;
                    }
                    String serviceKey = service.serviceKey();
                    String method = String.valueOf(row.get("method"));
                    double count = row.get("count") instanceof Number n ? n.doubleValue() : 0;
                    String key = method + "/" + row.get("outcome");
                    double[] prev = last.get(key);
                    double delta = prev == null || count < prev[0] ? 0 : count - prev[0];
                    double elapsedSec = prev == null ? 5 : Math.max(1, (now - prev[1]) / 1000.0);
                    prev = new double[]{count, now};
                    last.put(key, prev);

                    double[] calls = callsByService.computeIfAbsent(serviceKey,
                            k -> new double[4]);
                    double meanMs = row.get("meanMs") instanceof Number n ? n.doubleValue() : 0;
                    boolean err = !"ok".equals(row.get("outcome"));
                    calls[err ? 1 : 0] += delta;
                    calls[2] += meanMs * delta;
                    calls[3] += delta;
                }
            }
        }
        callsByService.forEach((serviceKey, c) -> {
            double qps = (c[0] + c[1]) / 5.0;
            double meanMs = c[3] > 0 ? c[2] / c[3] : 0;
            double errQps = c[1] / 5.0;
            qpsByService.put(serviceKey, new double[]{qps, meanMs, errQps});
            Deque<double[]> ring = history.computeIfAbsent(serviceKey, k -> new ArrayDeque<>());
            ring.addLast(new double[]{qps, meanMs, errQps});
            while (ring.size() > HISTORY) {
                ring.pollFirst();
            }
        });
        latest = qpsByService;
    }

    /** Current QPS/RT snapshot per service. */
    public Map<String, double[]> latest() {
        return latest;
    }

    /** Trend ring for one service: array of [qps, meanMs, errQps]. */
    public List<double[]> trend(String serviceKey) {
        Deque<double[]> ring = history.get(serviceKey);
        return ring == null ? List.of() : new ArrayList<>(ring);
    }
}
