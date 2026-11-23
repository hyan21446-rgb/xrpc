package com.xrpc.admin.probe;

import com.xrpc.admin.inspector.RegistryInspector.InstanceView;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Polls each instance's built-in admin endpoint ({@code metadata.adminPort})
 * in parallel and merges the JSON answers. Never throws per instance: an
 * unreachable or admin-disabled instance simply reports no data.
 */
@Component
public class InstanceProbe {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    public record InstanceStatus(String instanceId, String host, int adminPort,
                                 String application, Map<String, String> breakers,
                                 String error) {

        public boolean reachable() {
            return error == null;
        }
    }

    public CompletableFuture<InstanceStatus> probe(InstanceView instance) {
        if (instance.adminPort() == 0) {
            return CompletableFuture.completedFuture(new InstanceStatus(
                    instance.instanceId(), instance.host(), 0, "", Map.of(),
                    "admin endpoint disabled (xrpc.admin-port=0)"));
        }
        String base = "http://" + instance.host() + ":" + instance.adminPort() + "/xrpc/admin/";
        return getJson(base + "info").thenCombine(getJson(base + "circuit-breakers"),
                (info, breakers) -> {
                    String app = info.path("application").asText("");
                    Map<String, String> states = new java.util.LinkedHashMap<>();
                    breakers.fields().forEachRemaining(e -> states.put(e.getKey(), e.getValue().asText()));
                    return new InstanceStatus(instance.instanceId(), instance.host(),
                            instance.adminPort(), app, states, null);
                }).exceptionally(ex -> new InstanceStatus(instance.instanceId(), instance.host(),
                instance.adminPort(), "", Map.of(), rootMessage(ex)));
    }

    /** POST /drain to one instance: manual graceful-offline lever. */
    public String drain(InstanceView instance) {
        if (instance.adminPort() == 0) {
            return "{\"error\":\"admin endpoint disabled\"}";
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            "http://" + instance.host() + ":" + instance.adminPort() + "/xrpc/admin/drain"))
                    .POST(HttpRequest.BodyPublishers.ofString(""))
                    .timeout(Duration.ofSeconds(35))
                    .build();
            return http.send(request, HttpResponse.BodyHandlers.ofString()).body();
        } catch (Exception e) {
            return "{\"error\":\"" + rootMessage(e) + "\"}";
        }
    }

    private CompletableFuture<com.fasterxml.jackson.databind.JsonNode> getJson(String url) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(3)).GET().build();
                String body = http.send(request, HttpResponse.BodyHandlers.ofString()).body();
                return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }, java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
    }

    private static String rootMessage(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur.getMessage() == null ? cur.getClass().getSimpleName() : cur.getMessage();
    }
}
