package com.xrpc.test.demo.bench;

import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Throughput / latency benchmark over the real network stack (loopback TCP,
 * provider + consumer in one JVM for convenience). Each scenario warms up,
 * then runs closed-loop for a fixed wall-clock window.
 *
 * <pre>
 * mvn -q -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.bench.ThroughputBenchmark
 *   [--seconds=5] [--warmup=2] [--repeat=3] [--only=keyword]
 * </pre>
 * Each scenario runs {@code repeat} rounds; the table shows the best round
 * (max QPS) plus every round's QPS so background-noise variance stays visible.
 */
public final class ThroughputBenchmark {

    private static final String SMALL = "0123456789abcdef0123456789abcdef";   // 32 bytes

    public static class BenchServiceImpl implements BenchService {
        @Override
        public String echo(String payload) {
            return payload;
        }

        @Override
        public byte[] roundtrip(byte[] data) {
            return data;
        }

        @Override
        public CompletableFuture<String> echoAsync(String payload) {
            return CompletableFuture.completedFuture(payload);
        }

        @Override
        public void fire(String payload) {
            // fire-and-forget
        }

        @Override
        public String slow(String payload) {
            try {
                Thread.sleep(2);   // virtual thread parks: carrier is released
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return payload;
        }
    }

    private record Scenario(String name, int concurrency, long payloadBytes, Callable<Object> call) {
    }

    private record Result(long count, long errors, double qps, double avgUs, double p50Us,
                          double p99Us, double p999Us, double maxUs, String firstError) {
    }

    public static void main(String[] args) throws Exception {
        quietLogs();
        int warmup = intArg(args, "--warmup", 2);
        int seconds = intArg(args, "--seconds", 5);
        int repeat = intArg(args, "--repeat", 3);   // best-of-N: desktop noise, not the framework
        String only = arg(args, "--only", "");
        int httpPort = freePort();

        try (XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).httpPort(httpPort).build(),
                     new InMemoryRegistry());
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            provider.export(BenchService.class, new BenchServiceImpl(), "", "1.0.0");
            BenchService ref = consumer.refer(BenchService.class,
                    ReferenceConfig.create().timeoutMillis(30_000).retries(0));
            awaitProvider(ref);

            List<Scenario> scenarios = new ArrayList<>();
            for (int c : new int[]{1, 8, 32, 128}) {
                scenarios.add(new Scenario("sync echo 32B", c, 0, () -> ref.echo(SMALL)));
            }
            for (int size : new int[]{1024, 32 * 1024, 256 * 1024}) {
                byte[] data = randomBytes(size);
                scenarios.add(new Scenario("sync bytes " + human(size), 32, size,
                        () -> ref.roundtrip(data)));
            }
            scenarios.add(new Scenario("async echo 32B", 1, 0, () -> ref.echoAsync(SMALL).join()));
            scenarios.add(new Scenario("async echo 32B", 32, 0, () -> ref.echoAsync(SMALL).join()));
            scenarios.add(new Scenario("oneway 32B", 32, 0, () -> {
                ref.fire(SMALL);
                return null;
            }));
            HttpClient http = HttpClient.newHttpClient();
            for (int c : new int[]{1, 32}) {
                scenarios.add(new Scenario("http/json echo 32B", c, 0, httpCall(http, httpPort)));
            }
            for (int c : new int[]{32, 128}) {
                scenarios.add(new Scenario("provider sleep 2ms", c, 0, () -> ref.slow(SMALL)));
            }

            System.out.printf("env: %s %s, jdk %s, %d cpus | warmup %ds, measure %ds, "
                    + "1 TCP conn (multiplexed), hessian%n%n", System.getProperty("os.name"),
                    System.getProperty("os.arch"), System.getProperty("java.version"),
                    Runtime.getRuntime().availableProcessors(), warmup, seconds);
            System.out.printf("%-22s %5s %11s %9s %8s %8s %9s %10s %6s %-10s %s%n",
                    "scenario", "conc", "QPS", "avg(us)", "p50", "p99", "p99.9", "max", "err",
                    "payload MB/s", "per-round QPS (best shown)");
            System.out.println("-".repeat(132));

            List<String> errorSamples = new ArrayList<>();
            for (Scenario s : scenarios) {
                if (!only.isEmpty() && Arrays.stream(only.split(",")).noneMatch(s.name()::contains)) {
                    continue;
                }
                Result best = null;
                List<String> rounds = new ArrayList<>();
                for (int round = 0; round < repeat; round++) {
                    Result r = measure(s.call(), s.concurrency(), warmup, seconds);
                    rounds.add(String.format("%.0fK", r.qps() / 1000));
                    if (best == null || r.qps() > best.qps()) {
                        best = r;
                    }
                }
                if (!best.firstError().isEmpty()) {
                    errorSamples.add(s.name() + " @" + s.concurrency() + ": " + best.firstError());
                }
                String mbps = s.payloadBytes() > 0
                        ? String.format("%.1f", best.qps() * s.payloadBytes() / 1e6) : "";
                System.out.printf("%-22s %5d %,11.0f %9.1f %8.1f %8.1f %9.1f %10.1f %6d %-10s %s%n",
                        s.name(), s.concurrency(), best.qps(), best.avgUs(), best.p50Us(),
                        best.p99Us(), best.p999Us(), best.maxUs(), best.errors(), mbps,
                        String.join(" ", rounds));
            }
            errorSamples.forEach(e -> System.out.println("  ! " + e));
        }
    }

    /** Warm up at the same concurrency, then measure a fixed wall-clock window. */
    static Result measure(Callable<Object> call, int concurrency, int warmupSec, int seconds)
            throws Exception {
        System.gc();
        run(call, concurrency, TimeUnit.SECONDS.toNanos(warmupSec));
        return run(call, concurrency, TimeUnit.SECONDS.toNanos(seconds));
    }

    private static Result run(Callable<Object> call, int concurrency, long durationNanos)
            throws Exception {
        long deadline = System.nanoTime() + durationNanos;
        long[][] buffers = new long[concurrency][];
        AtomicLong errors = new AtomicLong();
        AtomicReference<Throwable> firstError = new AtomicReference<>();
        CountDownLatch go = new CountDownLatch(1);
        Thread[] threads = new Thread[concurrency];
        for (int i = 0; i < concurrency; i++) {
            final int idx = i;
            threads[i] = Thread.ofVirtual().name("bench-" + i).unstarted(() -> {
                long[] buf = new long[1 << 16];
                int n = 0;
                long failed = 0;
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                while (System.nanoTime() < deadline) {
                    long t0 = System.nanoTime();
                    try {
                        call.call();
                    } catch (Throwable t) {
                        failed++;
                        firstError.compareAndSet(null, t);
                    }
                    if (n == buf.length) {
                        buf = Arrays.copyOf(buf, n << 1);
                    }
                    buf[n++] = System.nanoTime() - t0;
                }
                errors.addAndGet(failed);
                buffers[idx] = Arrays.copyOf(buf, n);
            });
            threads[i].start();
        }
        long wallStart = System.nanoTime();
        go.countDown();
        for (Thread t : threads) {
            t.join();
        }
        double wallSec = (System.nanoTime() - wallStart) / 1e9;

        long[] all = new long[Arrays.stream(buffers).mapToInt(b -> b.length).sum()];
        int pos = 0;
        for (long[] b : buffers) {
            System.arraycopy(b, 0, all, pos, b.length);
            pos += b.length;
        }
        if (all.length == 0) {
            Throwable e = firstError.get();
            return new Result(0, errors.get(), 0, 0, 0, 0, 0, 0,
                    e == null ? "no samples" : e.toString());
        }
        Arrays.sort(all);
        double sum = 0;
        for (long v : all) {
            sum += v;
        }
        Throwable err = firstError.get();
        return new Result(all.length, errors.get(), all.length / wallSec, sum / all.length / 1e3,
                pct(all, 0.50) / 1e3, pct(all, 0.99) / 1e3, pct(all, 0.999) / 1e3,
                all[all.length - 1] / 1e3, err == null ? "" : err.toString());
    }

    private static long pct(long[] sorted, double q) {
        return sorted[(int) Math.min(sorted.length - 1, Math.round(q * (sorted.length - 1)))];
    }

    private static Callable<Object> httpCall(HttpClient http, int port) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/xrpc/" + BenchService.class.getName() + "/1.0.0/echo"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"args\":[\"" + SMALL + "\"]}"))
                .build();
        return () -> http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static void awaitProvider(BenchService ref) throws InterruptedException {
        long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(10);
        while (System.currentTimeMillis() < deadline) {
            try {
                if (SMALL.equals(ref.echo(SMALL))) {
                    return;
                }
            } catch (Throwable ignored) {
                // directory not populated yet
            }
            Thread.sleep(50);
        }
        throw new IllegalStateException("provider not reachable for benchmark");
    }

    private static byte[] randomBytes(int size) {
        byte[] data = new byte[size];
        new Random(42).nextBytes(data);
        return data;
    }

    private static String human(int bytes) {
        return bytes >= 1024 * 1024 ? (bytes / 1024 / 1024) + "MB" : (bytes / 1024) + "KB";
    }

    /** exec:java bypasses Spring, so logback would default to DEBUG and skew results. */
    private static void quietLogs() {
        try {
            ch.qos.logback.classic.Logger root = (ch.qos.logback.classic.Logger)
                    org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
            root.setLevel(ch.qos.logback.classic.Level.WARN);
        } catch (Throwable ignored) {
            // no logback on the classpath: nothing to quiet
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static int intArg(String[] args, String key, int fallback) {
        String value = arg(args, key, null);
        return value == null ? fallback : Integer.parseInt(value);
    }

    private static String arg(String[] args, String key, String fallback) {
        for (String a : args) {
            if (a.startsWith(key + "=")) {
                return a.substring(key.length() + 1);
            }
        }
        return fallback;
    }
}
