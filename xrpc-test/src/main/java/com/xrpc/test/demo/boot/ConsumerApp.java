package com.xrpc.test.demo.boot;

import com.xrpc.api.annotation.XrpcReference;
import com.xrpc.api.exception.XrpcBizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/**
 * Spring Boot demo consumer: direct-URL to the provider (zero external
 * dependency demo; switch to nacos registry for real topology). Start with:
 *
 * <pre>
 * mvn -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.boot.ConsumerApp \
 *     -Dexec.args="--spring.profiles.active=consumer"
 * </pre>
 *
 * Append {@code --loop} to keep calling at 1 call/s (live traffic for the
 * console dependency-topology and QPS/RT panels) until the process is stopped.
 */
// same rationale as ProviderApp: keep the sibling app class out of scanning
@SpringBootApplication(scanBasePackages = "com.xrpc.test.demo.boot.isolated")
@Import(ConsumerApp.DemoRunner.class)
public class ConsumerApp {

    public static class DemoRunner implements CommandLineRunner {

        private static final Logger log = LoggerFactory.getLogger(DemoRunner.class);

        @XrpcReference(version = "1.0.0", timeout = 1000)
        private BootEchoService echoService;

        @Override
        public void run(String... args) throws Exception {
            boolean loop = java.util.Arrays.asList(args).contains("--loop");
            // concurrent demo start: wait until the provider accepts calls
            for (int probe = 0; probe < 30; probe++) {
                try {
                    echoService.echo("warmup");
                    break;
                } catch (Exception e) {
                    Thread.sleep(1000);
                }
            }
            int ok = 0, rejected = 0;
            for (int i = 1; i <= 10; i++) {
                try {
                    log.info("call #{} -> {}", i, echoService.echo("hello-" + i));
                    ok++;
                } catch (Exception e) {
                    log.warn("call #{} rejected: {}", i, e.getMessage());
                    rejected++;
                }
            }
            log.info("burst summary: {} ok, {} rejected", ok, rejected);
            try {
                echoService.risky("boom");
            } catch (XrpcBizException e) {
                log.info("business exception propagated (never retried): {}", e.getMessage());
            } catch (Exception e) {
                log.warn("risky call failed (transport): {}", e.getMessage());
            }
            if (!loop) {
                log.info("demo finished");
                return;
            }
            // loop mode: 1 call/s so the console has live traffic; one risky
            // call every 10s shows up as a small steady errQps, the rest green.
            // Calls #3 and #7 of every 10 carry xrpc.tag=gray — they must land
            // on the gray provider instance (visible via the @port reply stamp).
            log.info("loop mode: 1 call/s until the process is stopped");
            for (int i = 1; ; i++) {
                boolean gray = i % 10 == 3 || i % 10 == 7;
                try {
                    if (gray) {
                        com.xrpc.api.context.RpcContext.getContext()
                                .setAttachment("xrpc.tag", "gray");
                    }
                    if (i % 10 == 0) {
                        echoService.risky("boom");
                    } else {
                        String reply = echoService.echo((gray ? "gray-" : "loop-") + i);
                        log.info("[{}] {} -> {}", gray ? "gray" : "std ", i, reply);
                    }
                } catch (XrpcBizException e) {
                    log.info("expected biz failure sample #{}: {}", i, e.getMessage());
                } catch (Exception e) {
                    log.warn("call #{} failed: {}", i, e.getMessage());
                } finally {
                    if (gray) {
                        com.xrpc.api.context.RpcContext.getContext().removeContext();
                    }
                }
                if (i % 30 == 0) {
                    log.info("loop heartbeat: {} calls sent", i);
                }
                Thread.sleep(1000);
            }
        }
    }

    public static void main(String[] args) {
        SpringApplication.run(ConsumerApp.class, args).close();
    }
}
