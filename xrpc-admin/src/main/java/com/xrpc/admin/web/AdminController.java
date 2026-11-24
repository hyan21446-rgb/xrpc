package com.xrpc.admin.web;

import com.xrpc.admin.inspector.RegistryInspector;
import com.xrpc.admin.inspector.RegistryInspector.InstanceView;
import com.xrpc.admin.inspector.RegistryInspector.ServiceSummary;
import com.xrpc.admin.probe.InstanceProbe;
import com.xrpc.admin.rule.RuleStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.CompletableFuture;

@RestController
@RequestMapping("/api")
public class AdminController {

    private final RegistryInspector inspector;
    private final InstanceProbe probe;
    private final RuleStore ruleStore;

    /** host:adminPort entries for instances invisible to the registry view. */
    @org.springframework.beans.factory.annotation.Value("${xrpc.admin.extra-instances:}")
    private String[] extraInstances;

    /** Aggregated QPS/RT per service (5s counter deltas) + 5-minute trend rings. */
    private final com.xrpc.admin.metrics.MetricsSampler metricsSampler;
    private final com.xrpc.admin.probe.GenericInvoker genericInvoker;

    public AdminController(RegistryInspector inspector, InstanceProbe probe, RuleStore ruleStore,
                           com.xrpc.admin.metrics.MetricsSampler metricsSampler,
                           com.xrpc.admin.probe.GenericInvoker genericInvoker) {
        this.inspector = inspector;
        this.probe = probe;
        this.ruleStore = ruleStore;
        this.metricsSampler = metricsSampler;
        this.genericInvoker = genericInvoker;
    }

    /** Service topology straight from the registry. */
    @GetMapping("/services")
    public List<ServiceSummary> services() {
        return inspector.listServices();
    }

    /** Aggregated per-instance breaker states (polled from admin endpoints). */
    @GetMapping("/status")
    public CompletableFuture<List<InstanceProbe.InstanceStatus>> status() {
        List<CompletableFuture<InstanceProbe.InstanceStatus>> futures = new java.util.ArrayList<>(
                inspector.listServices().stream()
                        .flatMap(s -> s.instances().stream())
                        .map(probe::probe)
                        .toList());
        // instances outside the registry view (direct-URL consumers etc.)
        for (String extra : extraInstances) {
            String trimmed = extra.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] hostPort = trimmed.split(":");
            if (hostPort.length == 2) {
                futures.add(probe.probeDirect(hostPort[0], Integer.parseInt(hostPort[1])));
            }
        }
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenApply(v -> futures.stream().map(CompletableFuture::join).toList());
    }

    /** Manual graceful-offline lever for one instance. */
    @PostMapping("/drain")
    public String drain(@RequestBody DrainRequest request) {
        return inspector.listServices().stream()
                .flatMap(s -> s.instances().stream())
                .filter(i -> i.host().equals(request.host()) && i.port() == request.rpcPort())
                .findFirst()
                .map(probe::drain)
                .orElse("{\"error\":\"instance not found in registry\"}");
    }

    public record TagRequest(String serviceKey, String host, int rpcPort, String tags) {
    }

    /**
     * Runtime gray-release lever: stamp/clear instance tags without restart.
     * Forwards to the instance's admin endpoint so the re-register happens on
     * the instance's own registry connection (native Nacos overwrite).
     */
    @PostMapping("/instances/tag")
    public String tag(@RequestBody TagRequest request) {
        return inspector.listServices().stream()
                .filter(s -> s.serviceKey().equals(request.serviceKey()))
                .flatMap(s -> s.instances().stream())
                .filter(i -> i.host().equals(request.host()) && i.port() == request.rpcPort()
                        && i.adminPort() > 0)
                .findFirst()
                .map(i -> probe.retag(i, request.tags()))
                .orElse("{\"ok\":false,\"error\":\"instance not found or admin endpoint disabled\"}");
    }

    public record DrainRequest(String host, int rpcPort) {
    }

    @GetMapping("/rule")
    public String rule(@RequestParam("dataId") String dataId) {
        return ruleStore.get(dataId);
    }

    public record RuleUpdate(String dataId, String content) {
    }

    @PostMapping("/rule")
    public String publishRule(@RequestBody RuleUpdate update) {
        ruleStore.publish(update.dataId(), update.content());
        return "{\"ok\":true}";
    }

    @GetMapping("/metrics")
    public java.util.Map<String, Object> metrics() {
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        java.util.List<java.util.Map<String, Object>> services = new java.util.ArrayList<>();
        metricsSampler.latest().forEach((serviceKey, v) -> {
            java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("serviceKey", serviceKey);
            row.put("qps", Math.round(v[0] * 10) / 10.0);
            row.put("meanMs", Math.round(v[1] * 10) / 10.0);
            row.put("errQps", Math.round(v[2] * 10) / 10.0);
            row.put("trend", metricsSampler.trend(serviceKey));
            services.add(row);
        });
        out.put("services", services);
        return out;
    }

    /** Service-test: method list of a service (from its first admin-capable instance). */
    @GetMapping("/methods")
    public String methods(@RequestParam("serviceKey") String serviceKey) {
        return inspector.listServices().stream()
                .filter(s -> s.serviceKey().equals(serviceKey))
                .flatMap(s -> s.instances().stream())
                .filter(i -> i.adminPort() > 0)
                .findFirst()
                .map(i -> probe.methods(i, serviceKey))
                .orElse("[]");
    }

    public record InvokeRequest(String serviceKey, String method, List<String> args,
                                String mode, String[] parameterTypes,
                                String host, int rpcPort) {
    }

    /** Service-test: local reflection on the instance, or generic call over the network. */
    @PostMapping("/invoke")
    public String invoke(@RequestBody InvokeRequest request) {
        if ("remote".equals(request.mode())) {
            if (request.host() != null && !request.host().isEmpty() && request.rpcPort() > 0) {
                return genericInvoker.invoke(request.serviceKey(), request.host(), request.rpcPort(),
                        request.method(), request.parameterTypes(), request.args());
            }
            return inspector.listServices().stream()
                    .filter(s -> s.serviceKey().equals(request.serviceKey()))
                    .flatMap(s -> s.instances().stream())
                    .findFirst()
                    .map(i -> genericInvoker.invoke(request.serviceKey(), i.host(), i.port(),
                            request.method(), request.parameterTypes(), request.args()))
                    .orElse("{\"ok\":false,\"error\":\"no registered instance for this service\"}");
        }
        var instances = inspector.listServices().stream()
                .filter(s -> s.serviceKey().equals(request.serviceKey()))
                .flatMap(s -> s.instances().stream())
                .toList();
        return instances.stream()
                .filter(i -> i.adminPort() > 0)
                .findFirst()
                .map(i -> probe.invoke(i, request.serviceKey(), request.method(), request.args()))
                .orElse("{\"ok\":false,\"error\":\"no admin-capable instance for this service\"}");
    }
}
