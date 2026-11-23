package com.xrpc.test.demo;

import com.xrpc.api.exception.XrpcException;
import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.registry.memory.InMemoryRegistry;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Standalone consumer process: direct-URL loop caller emitting machine-parsable
 * markers for the acceptance script:
 *
 * <pre>
 * [OK] seq=<n> result=<value>        - successful call
 * [ERR] seq=<n> type=<exceptionClass> - failed call (loop continues)
 * </pre>
 *
 * Runs for {@code args[0]} seconds (default 30), interval {@code args[1]} ms
 * (default 200).
 */
public final class DemoConsumer {

    public static void main(String[] args) throws Exception {
        int durationSeconds = args.length > 0 ? Integer.parseInt(args[0]) : 30;
        long intervalMillis = args.length > 1 ? Long.parseLong(args[1]) : 200;
        String url = args.length > 2 ? args[2] : "127.0.0.1:20880";

        XrpcBootstrap bootstrap = XrpcBootstrap.start(
                com.xrpc.core.config.XrpcSettings.builder().application("demo-consumer").build(),
                new InMemoryRegistry());
        EchoService echo = bootstrap.refer(EchoService.class,
                ReferenceConfig.create().url(url).retries(0));

        AtomicLong seq = new AtomicLong();
        long deadline = System.currentTimeMillis() + durationSeconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            long n = seq.incrementAndGet();
            try {
                String result = echo.echo("m1-" + n);
                System.out.println("[OK] seq=" + n + " result=" + result);
            } catch (XrpcException e) {
                System.out.println("[ERR] seq=" + n + " type=" + e.getClass().getSimpleName());
            }
            Thread.sleep(intervalMillis);
        }
        bootstrap.close();
        System.out.println("[CONSUMER-DONE] calls=" + seq.get());
    }

    private DemoConsumer() {
    }
}
