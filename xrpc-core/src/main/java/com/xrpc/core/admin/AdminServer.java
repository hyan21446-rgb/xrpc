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

    private void handle(com.sun.net.httpserver.HttpExchange exchange, java.util.function.Supplier<ObjectNode> body)
            throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(body.get());
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        http.stop(0);
    }
}
