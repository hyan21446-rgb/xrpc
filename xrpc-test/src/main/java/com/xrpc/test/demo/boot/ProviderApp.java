package com.xrpc.test.demo.boot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/**
 * Spring Boot demo provider. Start with:
 *
 * <pre>
 * mvn -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.boot.ProviderApp \
 *     -Dexec.args="--spring.profiles.active=provider"
 * </pre>
 */
// scanBasePackages points at an empty package ON PURPOSE: the sibling ConsumerApp
// is itself an @Configuration (via @SpringBootApplication) and would otherwise be
// picked up by component scanning, importing its DemoRunner into this process.
// All beans here come from the explicit @Import + starter auto-configuration.
@SpringBootApplication(scanBasePackages = "com.xrpc.test.demo.boot.isolated")
@Import(BootEchoServiceImpl.class)
public class ProviderApp {

    /** MeterRegistry for the metrics demo (Boot only auto-configures one with actuator). */
    @org.springframework.context.annotation.Bean
    static io.micrometer.core.instrument.MeterRegistry meterRegistry() {
        return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    }

    public static void main(String[] args) {
        SpringApplication.run(ProviderApp.class, args);
    }
}
