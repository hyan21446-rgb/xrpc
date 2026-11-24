package com.xrpc.mesh;

import com.xrpc.api.extension.Registry;
import com.xrpc.registry.memory.InMemoryRegistry;
import com.xrpc.registry.nacos.NacosRegistry;
import com.xrpc.remoting.server.XrpcServer;

/** Standalone reference sidecar. Usage: --port 20890 --registry-type nacos --registry-address host:port */
public final class SidecarMain {

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(arg(args, "--port", "20890"));
        String type = arg(args, "--registry-type", "nacos");
        String address = arg(args, "--registry-address", "127.0.0.1:8848");
        Registry registry = switch (type) {
            case "memory" -> new InMemoryRegistry();
            case "nacos" -> new NacosRegistry(address);
            default -> throw new IllegalArgumentException("unsupported registry type: " + type);
        };
        SidecarHandler handler = new SidecarHandler(registry);
        XrpcServer server = new XrpcServer(port, handler);
        server.start();
        System.out.println("xrpc sidecar listening on " + port + " (registry=" + type + ")");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            handler.close();
            try {
                server.close();
            } catch (Exception ignored) {
                // shutdown best effort
            }
        }));
    }

    private static String arg(String[] args, String key, String fallback) {
        for (int i = 0; i < args.length - 1; i++) {
            if (key.equals(args[i])) {
                return args[i + 1];
            }
        }
        return fallback;
    }
}
