package com.xrpc.core;

import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HTTP/JSON is a second transport over the same exported services and filters. */
class HttpJsonProtocolTest {

    interface EchoService {
        String echo(String msg);

        String risky(String msg);
    }

    static class EchoServiceImpl implements EchoService {
        @Override
        public String echo(String msg) {
            return "echo:" + msg;
        }

        @Override
        public String risky(String msg) {
            throw new IllegalArgumentException("intentional:" + msg);
        }
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @Test
    void httpJsonReachesTheSameImplementation() throws Exception {
        int port = freePort();
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).httpPort(port).build(),
                new InMemoryRegistry())) {
            provider.export(EchoService.class, new EchoServiceImpl(), "", "1.0.0");
            HttpClient client = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + port + "/xrpc/"
                    + EchoService.class.getName() + "/1.0.0/";

            HttpResponse<String> ok = client.send(HttpRequest.newBuilder(URI.create(base + "echo"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers
                            .ofString("{\"args\":[\"hello\"]}")).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, ok.statusCode());
            assertTrue(ok.body().contains("\"code\":0"));
            assertTrue(ok.body().contains("echo:hello"));

            HttpResponse<String> fail = client.send(HttpRequest.newBuilder(URI.create(base + "risky"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers
                            .ofString("{\"args\":[\"boom\"]}")).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertEquals(200, fail.statusCode());
            assertTrue(fail.body().contains("\"code\":1"));
            assertTrue(fail.body().contains("intentional:boom"));
        }
    }
}
