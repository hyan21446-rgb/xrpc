package com.xrpc.test.demo;

import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;

/**
 * Standalone provider process: exports {@link EchoService} on a fixed port.
 * Registry choice is irrelevant for direct-URL demos; memory mode keeps the
 * process dependency-free.
 */
public final class DemoProvider {

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 20880;
        XrpcBootstrap bootstrap = XrpcBootstrap.start(
                XrpcSettings.builder().application("demo-provider").serverPort(port).build(),
                new InMemoryRegistry());
        bootstrap.export(EchoService.class, (EchoService) msg ->
                "echo: " + msg + " (pid=" + ProcessHandle.current().pid() + ")", "", "1.0.0");
        System.out.println("[PROVIDER-READY] port=" + port + " pid=" + ProcessHandle.current().pid());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                bootstrap.close();
            } catch (Exception ignored) {
            }
        }));
        Thread.currentThread().join();
    }

    private DemoProvider() {
    }
}
