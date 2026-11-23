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
                                 java.util.List<String> exportedServices,
                                 java.util.List<java.util.Map<String, Object>> references,
                                 String error) {

        public boolean reachable() {
            return error == null;
        }
    }

    public CompletableFuture<InstanceStatus> probe(InstanceView instance) {
        if (instance.adminPort() == 0) {
            return CompletableFuture.completedFuture(new InstanceStatus(
                    instance.instanceId(), instance.host(), 0, "", Map.of(),
                    java.util.List.of(), java.util.List.of(),
                    "admin endpoint disabled (xrpc.admin-port=0)"));
        }
        return probeAdmin(instance.instanceId(), instance.host(), instance.adminPort());
    }

    /**
     * Direct probe for instances outside the registry view (e.g. direct-URL
     * consumers wired in via xrpc.admin.extra-instances) so their reference
     * views still feed the dependency topology.
     */
    public CompletableFuture<InstanceStatus> probeDirect(String host, int adminPort) {
        return probeAdmin("extra:" + host + ":" + adminPort, host, adminPort);
    }

    private CompletableFuture<InstanceStatus> probeAdmin(String instanceId, String host, int adminPort) {
        String base = "http://" + host + ":" + adminPort + "/xrpc/admin/";
        return getJson(base + "info").thenCombine(getJson(base + "circuit-breakers"),
                (info, breakers) -> {
                    String app = info.path("application").asText("");
                    Map<String, String> states = new java.util.LinkedHashMap<>();
                    breakers.fields().forEachRemaining(e -> states.put(e.getKey(), e.getValue().asText()));
                    java.util.List<String> exported = new java.util.ArrayList<>();
                    info.path("exportedServices").forEach(e -> exported.add(e.asText()));
                    java.util.List<java.util.Map<String, Object>> refs = new java.util.ArrayList<>();
                    info.path("references").forEach(r -> {
                        java.util.Map<String, Object> ref = new java.util.LinkedHashMap<>();
                        ref.put("serviceKey", r.path("serviceKey").asText());
                        ref.put("instanceCount", r.path("instanceCount").asInt());
                        ref.put("restoredFromSnapshot", r.path("restoredFromSnapshot").asBoolean());
                        refs.add(ref);
                    });
                    return new InstanceStatus(instanceId, host, adminPort, app, states, exported, refs, null);
                }).exceptionally(ex -> new InstanceStatus(instanceId, host, adminPort, "", Map.of(),
                java.util.List.of(), java.util.List.of(), rootMessage(ex)));
    }

    /** Pull one instance's /metrics snapshot (console QPS/RT panel). */
    public java.util.List<java.util.Map<String, Object>> metrics(InstanceView instance) {
        if (instance.adminPort() == 0) {
            return java.util.List.of();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            "http://" + instance.host() + ":" + instance.adminPort() + "/xrpc/admin/metrics"))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            String body = http.send(request, HttpResponse.BodyHandlers.ofString()).body();
            java.util.List<java.util.Map<String, Object>> rows = new java.util.ArrayList<>();
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).forEach(n -> {
                java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
                n.fields().forEachRemaining(e -> row.put(e.getKey(), e.getValue().isNumber()
                        ? e.getValue().asDouble() : e.getValue().asText()));
                rows.add(row);
            });
            return rows;
        } catch (Exception e) {
            return java.util.List.of();
        }
    }

    /** Forward POST /retag: runtime tag stamp via the instance's own connection. */
    public String retag(InstanceView instance, String tags) {
        if (instance.adminPort() == 0) {
            return "{\"ok\":false,\"error\":\"admin endpoint disabled\"}";
        }
        try {
            com.fasterxml.jackson.databind.node.ObjectNode body =
                    new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
            body.put("tags", tags == null ? "" : tags);
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            "http://" + instance.host() + ":" + instance.adminPort() + "/xrpc/admin/retag"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                    .timeout(Duration.ofSeconds(8))
                    .build();
            return http.send(request, HttpResponse.BodyHandlers.ofString()).body();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + rootMessage(e) + "\"}";
        }
    }

    /** Forward GET /methods of one instance (service-test page). */
    public String methods(InstanceView instance, String serviceKey) {
        if (instance.adminPort() == 0) {
            return "[]";
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            "http://" + instance.host() + ":" + instance.adminPort()
                                    + "/xrpc/admin/methods?serviceKey=" + java.net.URLEncoder
                                    .encode(serviceKey, java.nio.charset.StandardCharsets.UTF_8)))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            return http.send(request, HttpResponse.BodyHandlers.ofString()).body();
        } catch (Exception e) {
            return "[]";
        }
    }

    /** Forward POST /invoke of one instance (service-test execution). */
    public String invoke(InstanceView instance, String serviceKey, String method, java.util.List<String> args) {
        if (instance.adminPort() == 0) {
            return "{\"ok\":false,\"error\":\"admin endpoint disabled\"}";
        }
        try {
            com.fasterxml.jackson.databind.node.ObjectNode body =
                    new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
            body.put("serviceKey", serviceKey).put("method", method);
            com.fasterxml.jackson.databind.node.ArrayNode arr = body.putArray("args");
            args.forEach(arr::add);
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            "http://" + instance.host() + ":" + instance.adminPort() + "/xrpc/admin/invoke"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                    .timeout(Duration.ofSeconds(10))
                    .build();
            return http.send(request, HttpResponse.BodyHandlers.ofString()).body();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + rootMessage(e) + "\"}";
        }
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
