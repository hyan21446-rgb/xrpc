package com.xrpc.test.starter;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Shared fixture for starter integration tests: boots the xrpc auto
 * configuration in local mode (memory registry, random port). Tests compose
 * it via {@code @SpringBootTest(classes = {StarterTestConfig.class, ...})}
 * and add their own beans on top.
 */
@AutoConfiguration
@Import(com.xrpc.spring.boot.XrpcAutoConfiguration.class)
public class StarterTestConfig {
}
