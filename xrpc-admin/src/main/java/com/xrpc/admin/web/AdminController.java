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

    public AdminController(RegistryInspector inspector, InstanceProbe probe, RuleStore ruleStore) {
        this.inspector = inspector;
        this.probe = probe;
        this.ruleStore = ruleStore;
    }

    /** Service topology straight from the registry. */
    @GetMapping("/services")
    public List<ServiceSummary> services() {
        return inspector.listServices();
    }

    /** Aggregated per-instance breaker states (polled from admin endpoints). */
    @GetMapping("/status")
    public CompletableFuture<List<InstanceProbe.InstanceStatus>> status() {
        List<CompletableFuture<InstanceProbe.InstanceStatus>> futures =
                inspector.listServices().stream()
                        .flatMap(s -> s.instances().stream())
                        .map(probe::probe)
                        .toList();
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

    public record InvokeRequest(String serviceKey, String method, List<String> args) {
    }

    /** Service-test: invoke on the first admin-capable instance of the service. */
    @PostMapping("/invoke")
    public String invoke(@RequestBody InvokeRequest request) {
        return inspector.listServices().stream()
                .filter(s -> s.serviceKey().equals(request.serviceKey()))
                .flatMap(s -> s.instances().stream())
                .filter(i -> i.adminPort() > 0)
                .findFirst()
                .map(i -> probe.invoke(i, request.serviceKey(), request.method(), request.args()))
                .orElse("{\"ok\":false,\"error\":\"no admin-capable instance for this service\"}");
    }
}
