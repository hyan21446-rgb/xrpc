package com.xrpc.core;

import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Built-in admin endpoint: info / circuit-breakers / drain, served on
 * loopback by the JDK HttpServer inside XrpcBootstrap.
 */
class AdminServerTest {

    interface AdminService {
        String ping();
    }

    static class AdminServiceImpl implements AdminService {
        @Override
        public String ping() {
            return "pong";
        }
    }

    @Test
    void exposesInfoBreakersAndDrain() throws Exception {
        InMemoryRegistry registry = new InMemoryRegistry();
        try (XrpcBootstrap bootstrap = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).adminPort(18090).build(), registry)) {

            int adminPort = bootstrap.adminPort();
            bootstrap.enableCircuitBreaker();
            bootstrap.export(AdminService.class, new AdminServiceImpl(), "", "1.0.0");
            bootstrap.refer(AdminService.class, ReferenceConfig.create());

            HttpClient http = HTTP;
            String base = "http://127.0.0.1:" + adminPort + "/xrpc/admin/";

            // info: application + exported + references
            String info = get(http, base + "info");
            assertTrue(info.contains("AdminService"));
            assertTrue(info.contains("exportedServices"));

            // circuit-breakers: enabled filter responds (no rule = no entries yet)
            assertEquals(200, status(http, base + "circuit-breakers"));

            // drain: instance evicted from registry, RPC server stays up
            String drain = post(http, base + "drain");
            assertTrue(drain.contains("\"drained\":true"));
            String serviceKey = AdminService.class.getName() + ":1.0.0";
            assertTrue(registry.cachedInstances(serviceKey).isEmpty(),
                    "drain must evict this process from the registry");
        }
    }

    private static int status(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    /** ProxySelector.of(null): never route loopback calls through a system proxy. */
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .proxy(java.net.ProxySelector.of(null)).build();


    private static String get(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }

    private static String post(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                        .POST(HttpRequest.BodyPublishers.ofString("")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }
}
