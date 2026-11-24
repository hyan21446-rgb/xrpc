package com.xrpc.core.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xrpc.common.protocol.ResponseCode;
import com.xrpc.common.protocol.XrpcRequest;
import com.xrpc.common.protocol.XrpcResponse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Optional second protocol on the same exported services: HTTP/JSON for
 * cross-language clients and curl debugging. Same dispatch/filter chain as the
 * binary protocol — this is a transport adapter, not a parallel kernel.
 *
 * <pre>
 * POST /xrpc/{interfaceName}/{version}/{method}[?types=a,b]
 * {"args": [...], "attachments": {"xrpc.tag": "gray"}}
 * -> {"code": 0, "data": ...}  |  {"code": 1, "message": "..."}
 * </pre>
 */
public final class HttpJsonServer {

    private final HttpServer server;
    private final ProviderServerHandler handler;
    private final ObjectMapper mapper = new ObjectMapper();

    public HttpJsonServer(int port, ProviderServerHandler handler) throws IOException {
        this.handler = handler;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/xrpc/", this::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            if (!"POST".equals(exchange.getRequestMethod())) {
                out.put("code", ResponseCode.BAD_REQUEST.value());
                out.put("message", "POST required");
                returnJson(exchange, 405, out);
                return;
            }
            String[] path = exchange.getRequestURI().getPath().split("/");
            // /xrpc/{interface}/{version}/{method}
            if (path.length < 5 || path[1].isEmpty() || path[4].isEmpty()) {
                throw new IllegalArgumentException(
                        "path must be /xrpc/{interface}/{version}/{method}");
            }
            String serviceKey = path[2] + ":" + path[3];
            String method = java.net.URLDecoder.decode(path[4], StandardCharsets.UTF_8);
            JsonNode body = mapper.readTree(exchange.getRequestBody());
            JsonNode argsNode = body.path("args");
            List<Object> args = new ArrayList<>();
            if (argsNode.isArray()) {
                argsNode.forEach(n -> args.add(mapper.convertValue(n, Object.class)));
            }
            Object[] arguments = args.toArray();
            String[] types = explicitTypes(exchange.getRequestURI().getRawQuery());
            if (types == null) {
                types = handler.resolveParameterTypes(serviceKey, method, arguments.length);
            }
            if (types == null) {
                throw new IllegalArgumentException("method not found or ambiguous: " + method);
            }
            XrpcRequest request = new XrpcRequest();
            request.setServiceName(path[2]);
            request.setVersion(path[3]);
            request.setMethodName(method);
            request.setParameterTypes(types);
            request.setArguments(arguments);
            Map<String, String> attachments = new LinkedHashMap<>();
            JsonNode extras = body.path("attachments");
            extras.fields().forEachRemaining(e -> attachments.put(
                    e.getKey(), e.getValue().asText()));
            request.setAttachments(attachments);

            XrpcResponse response = handler.dispatch(request);
            out.put("code", response.getCode());
            if (response.getData() != null) {
                out.put("data", response.getData());
            }
            if (response.getMessage() != null) {
                out.put("message", response.getMessage());
            }
            returnJson(exchange, 200, out);
        } catch (Throwable t) {
            out.put("code", ResponseCode.BAD_REQUEST.value());
            out.put("message", String.valueOf(t.getMessage()));
            returnJson(exchange, 200, out);
        }
    }

    private static String[] explicitTypes(String rawQuery) {
        if (rawQuery == null) {
            return null;
        }
        for (String pair : rawQuery.split("&")) {
            if (pair.startsWith("types=")) {
                String value = java.net.URLDecoder.decode(pair.substring(6), StandardCharsets.UTF_8);
                return value.isEmpty() ? new String[0] : value.split(",");
            }
        }
        return null;
    }

    private void returnJson(HttpExchange exchange, int status, Map<String, Object> body)
            throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(body);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
