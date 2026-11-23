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
@SpringBootApplication
@Import(BootEchoServiceImpl.class)
public class ProviderApp {

    public static void main(String[] args) {
        SpringApplication.run(ProviderApp.class, args);
    }
}
