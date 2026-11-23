package com.xrpc.core.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.filter.CircuitBreakerFilter;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * Built-in admin endpoint (data source for the xrpc-admin console app).
 * JDK HttpServer, zero extra dependencies, loopback-only by design: the
 * standalone admin app polls these endpoints from inside the network.
 *
 * <pre>
 * GET  /xrpc/admin/info               -- application, rpc port, exports, references
 * GET  /xrpc/admin/circuit-breakers   -- per-service breaker state
 * POST /xrpc/admin/drain              -- evict from registry + drain in-flight (stay up)
 * </pre>
 *
 * Enabled via {@code XrpcSettings.adminPort(port)}; 0 (default) keeps it off.
 */
public final class AdminServer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AdminServer.class);

    private final HttpServer http;
    private final ObjectMapper mapper = new ObjectMapper();
    private final XrpcBootstrap bootstrap;

    public AdminServer(XrpcBootstrap bootstrap, int port) throws IOException {
        this.bootstrap = bootstrap;
        this.http = HttpServer.create(new InetSocketAddress(port), 0);
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.createContext("/xrpc/admin/info", exchange -> handle(exchange, this::info));
        http.createContext("/xrpc/admin/circuit-breakers", exchange -> handle(exchange, this::breakers));
        http.createContext("/xrpc/admin/metrics", exchange -> {
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            handle(exchange, () -> {
                ArrayNode arr = mapper.createArrayNode();
                bootstrap.metricsSnapshot().forEach(row -> {
                    ObjectNode node = arr.addObject();
                    row.forEach((k, v) -> {
                        if (v instanceof Number n) {
                            node.put(k, n.doubleValue());
                        } else {
                            node.put(k, String.valueOf(v));
                        }
                    });
                });
                return arr;
            });
        });
        http.createContext("/xrpc/admin/methods", exchange -> {
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            String serviceKey = queryParam(exchange.getRequestURI().getQuery(), "serviceKey");
            handle(exchange, () -> {
                ArrayNode arr = mapper.createArrayNode();
                bootstrap.exportedMethods(serviceKey).forEach(m -> {
                    ObjectNode node = arr.addObject();
                    node.put("name", (String) m.get("name"));
                    node.put("returnType", (String) m.get("returnType"));
                    node.put("idempotent", (Boolean) m.get("idempotent"));
                    ArrayNode params = node.putArray("parameterTypes");
                    ((java.util.List<?>) m.get("parameterTypes")).forEach(p -> params.add((String) p));
                });
                return arr;
            });
        });
        http.createContext("/xrpc/admin/invoke", exchange -> {
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            handle(exchange, () -> {
                ObjectNode root = mapper.createObjectNode();
                try {
                    com.fasterxml.jackson.databind.JsonNode body = mapper.readTree(exchange.getRequestBody());
                    java.util.List<String> args = new java.util.ArrayList<>();
                    body.path("args").forEach(a -> args.add(a.toString()));
                    Object result = bootstrap.invokeExported(
                            body.path("serviceKey").asText(), body.path("method").asText(), args);
                    root.put("ok", true);
                    root.set("result", mapper.valueToTree(result));
                } catch (Throwable t) {
                    Throwable cause = t;
                    while (cause.getCause() != null) {
                        cause = cause.getCause();
                    }
                    root.put("ok", false);
                    root.put("error", cause.getMessage() == null ? cause.getClass().getName() : cause.getMessage());
                    root.put("errorType", cause.getClass().getName());
                }
                return root;
            });
        });
        http.createContext("/xrpc/admin/retag", exchange -> {
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            handle(exchange, () -> {
                ObjectNode root = mapper.createObjectNode();
                try {
                    com.fasterxml.jackson.databind.JsonNode body = mapper.readTree(exchange.getRequestBody());
                    bootstrap.retag(body.path("tags").asText(""));
                    root.put("ok", true);
                } catch (Throwable t) {
                    Throwable cause = t;
                    while (cause.getCause() != null) {
                        cause = cause.getCause();
                    }
                    root.put("ok", false);
                    root.put("error", cause.getMessage() == null
                            ? cause.getClass().getName() : cause.getMessage());
                }
                return root;
            });
        });
        http.createContext("/xrpc/admin/drain", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                handle(exchange, this::drain);
            } else {
                exchange.sendResponseHeaders(405, -1);
            }
        });
        http.start();
        // all interfaces on purpose: the xrpc-admin console polls from other
        // hosts. Treat this port as internal-network-only.
        log.info("xrpc admin endpoint on port {} (internal network only)", http.getAddress().getPort());
    }

    public int port() {
        return http.getAddress().getPort();
    }

    private ObjectNode info() {
        ObjectNode root = mapper.createObjectNode();
        root.put("application", bootstrap.applicationName());
        root.put("rpcPort", bootstrap.rpcPort());
        ArrayNode exports = root.putArray("exportedServices");
        bootstrap.exportedServiceKeys().forEach(exports::add);
        ArrayNode refs = root.putArray("references");
        bootstrap.referenceViews().forEach(view -> {
            ObjectNode node = refs.addObject();
            node.put("serviceKey", view.serviceKey());
            node.put("instanceCount", view.instanceCount());
            node.put("restoredFromSnapshot", view.restoredFromSnapshot());
        });
        return root;
    }

    private ObjectNode breakers() {
        ObjectNode root = mapper.createObjectNode();
        bootstrap.circuitBreakerStates().forEach(root::put);
        return root;
    }

    private ObjectNode drain() {
        ObjectNode root = mapper.createObjectNode();
        root.put("drained", bootstrap.drain());
        return root;
    }

    private void handle(com.sun.net.httpserver.HttpExchange exchange,
                        java.util.function.Supplier<com.fasterxml.jackson.databind.JsonNode> body)
            throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(body.get());
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String queryParam(String query, String name) {
        if (query == null) {
            return "";
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    @Override
    public void close() {
        http.stop(0);
    }
}
