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
 */
// same rationale as ProviderApp: keep the sibling app class out of scanning
@SpringBootApplication(scanBasePackages = "com.xrpc.test.demo.boot.isolated")
@Import(ConsumerApp.DemoRunner.class)
public class ConsumerApp {

    public static class DemoRunner implements CommandLineRunner {

        private static final Logger log = LoggerFactory.getLogger(DemoRunner.class);

        @XrpcReference(version = "1.0.0", url = "127.0.0.1:20881", timeout = 1000)
        private BootEchoService echoService;

        @Override
        public void run(String... args) {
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
            }
            log.info("demo finished");
        }
    }

    public static void main(String[] args) {
        SpringApplication.run(ConsumerApp.class, args).close();
    }
}
