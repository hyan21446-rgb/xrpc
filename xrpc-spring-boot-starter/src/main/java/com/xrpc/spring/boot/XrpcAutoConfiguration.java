package com.xrpc.spring.boot;

import com.xrpc.api.extension.Registry;
import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryDynamicConfig;
import com.xrpc.registry.memory.InMemoryRegistry;
import com.xrpc.registry.nacos.NacosDynamicConfig;
import com.xrpc.registry.nacos.NacosRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Wires the Spring-free kernel into a Boot application: one shared
 * {@link XrpcBootstrap}, annotation-driven export/reference via a
 * {@link XrpcAnnotationBeanPostProcessor}.
 */
@AutoConfiguration
@EnableConfigurationProperties(XrpcProperties.class)
public class XrpcAutoConfiguration {

    @Bean(destroyMethod = "close")
    public XrpcBootstrap xrpcBootstrap(XrpcProperties props,
                                       org.springframework.beans.factory.ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meterRegistryProvider)
            throws Exception {
        Registry registry = buildRegistry(props);
        com.xrpc.api.extension.DynamicConfig dynamicConfig = buildDynamicConfig(props);
        XrpcSettings settings = XrpcSettings.builder()
                .application(props.getApplication())
                .serverPort(props.getPort())
                .defaultTimeoutMillis(props.getTimeoutMillis())
                .defaultRetries(props.getRetries())
                .traceEnabled(props.isTraceEnabled())
                .adminPort(props.getAdminPort())
                .tags(props.getTags())
                .weight(props.getWeight())
                .httpPort(props.getHttpPort())
                .meshEnabled(props.isMeshEnabled())
                .meshSidecar(props.getMeshSidecar())
                .build();
        XrpcBootstrap bootstrap = XrpcBootstrap.start(settings, registry, dynamicConfig);
        if (props.isRateLimitEnabled()) {
            bootstrap.enableRateLimit();
        }
        if (props.isCircuitBreakerEnabled()) {
            bootstrap.enableCircuitBreaker();
        }
        String token = props.getAuthToken();
        if (token != null && !token.isEmpty()) {
            bootstrap.enableTokenAuth(() -> token);
        }
        // attach metrics inside the bootstrap bean so every proxy created later sees it
        io.micrometer.core.instrument.MeterRegistry meterRegistry = meterRegistryProvider.getIfAvailable();
        if (meterRegistry != null) {
            bootstrap.addFilter(new com.xrpc.spring.boot.filter.MetricsFilter(meterRegistry));
            // feed the built-in admin /metrics endpoint (console QPS/RT panels)
            bootstrap.metricsProvider(() -> micrometerSnapshot(meterRegistry));
        }
        return bootstrap;
    }

    /** Flatten xrpc.calls timers into admin-endpoint rows. */
    private static java.util.List<java.util.Map<String, Object>> micrometerSnapshot(
            io.micrometer.core.instrument.MeterRegistry registry) {
        java.util.List<java.util.Map<String, Object>> out = new java.util.ArrayList<>();
        registry.find("xrpc.calls").timers().forEach(t -> {
            java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("service", t.getId().getTag("service"));
            row.put("method", t.getId().getTag("method"));
            row.put("side", t.getId().getTag("side"));
            row.put("outcome", t.getId().getTag("outcome"));
            row.put("count", t.count());
            row.put("meanMs", t.mean(java.util.concurrent.TimeUnit.MILLISECONDS));
            row.put("maxMs", t.max(java.util.concurrent.TimeUnit.MILLISECONDS));
            out.add(row);
        });
        return out;
    }

    private Registry buildRegistry(XrpcProperties props) throws Exception {
        return switch (props.getRegistryType()) {
            case "nacos" -> new NacosRegistry(props.getRegistryAddress());
            case "zookeeper" -> new com.xrpc.registry.zookeeper.ZookeeperRegistry(props.getRegistryAddress());
            case "memory" -> new InMemoryRegistry();
            default -> throw new IllegalStateException(
                    "unknown xrpc.registry-type '" + props.getRegistryType() + "' (memory|nacos|zookeeper)");
        };
    }

    private com.xrpc.api.extension.DynamicConfig buildDynamicConfig(XrpcProperties props) throws Exception {
        return switch (props.getRegistryType()) {
            case "nacos" -> new NacosDynamicConfig(props.getRegistryAddress());
            // zookeeper mode: rules via in-memory impl (pair with nacos when rules are needed)
            default -> new InMemoryDynamicConfig();
        };
    }

    @Bean
    public XrpcAnnotationBeanPostProcessor xrpcAnnotationBeanPostProcessor(XrpcBootstrap bootstrap) {
        return new XrpcAnnotationBeanPostProcessor(bootstrap);
    }
}
