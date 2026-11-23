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

    interface MathService {
        int add(int a, int b);
    }

    static class MathServiceImpl implements MathService {
        @Override
        public int add(int a, int b) {
            return a + b;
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

    @Test
    void serviceTestListsMethodsAndInvokesLocally() throws Exception {
        InMemoryRegistry registry = new InMemoryRegistry();
        try (XrpcBootstrap bootstrap = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).adminPort(18093).build(), registry)) {
            bootstrap.export(MathService.class, new MathServiceImpl(), "", "1.0.0");
            HttpClient http = HTTP;
            String base = "http://127.0.0.1:" + bootstrap.adminPort() + "/xrpc/admin/";
            String serviceKey = MathService.class.getName() + ":1.0.0";

            // method list with signatures
            String methods = get(http, base + "methods?serviceKey=" + serviceKey);
            assertTrue(methods.contains("\"name\":\"add\""));
            assertTrue(methods.contains("int"));

            // invoke: JSON args deserialized against declared parameter types
            String invoke = post(http, base + "invoke",
                    "{\"serviceKey\":\"" + serviceKey + "\",\"method\":\"add\",\"args\":[20,22]}");
            assertTrue(invoke.contains("\"ok\":true"));
            assertTrue(invoke.contains("\"result\":42"));

            // unknown method surfaces a structured error, not a 500
            String bad = post(http, base + "invoke",
                    "{\"serviceKey\":\"" + serviceKey + "\",\"method\":\"nope\",\"args\":[]}");
            assertTrue(bad.contains("\"ok\":false"));
            assertTrue(bad.contains("not found"));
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
        return post(http, url, "");
    }

    private static String post(HttpClient http, String url, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }
}
