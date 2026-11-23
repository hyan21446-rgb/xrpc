package com.xrpc.admin;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Standalone xrpc ops console. Point it at the same registry/config center
 * the services use, then browse topology, breaker states and rules:
 *
 * <pre>
 * xrpc.registry-type: nacos      # or zookeeper
 * xrpc.registry-address: 127.0.0.1:8848
 * server.port: 18080
 * </pre>
 *
 * Topology comes from the registry; breaker states are polled from each
 * instance's built-in admin endpoint (metadata key "adminPort"); rule edits
 * publish to the dynamic config center (nacos only in this version).
 */
@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class AdminApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdminApplication.class, args);
    }
}
