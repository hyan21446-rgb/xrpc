package com.xrpc.spring.boot;

import com.xrpc.api.extension.Registry;
import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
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
    public XrpcBootstrap xrpcBootstrap(XrpcProperties props) throws Exception {
        Registry registry = buildRegistry(props);
        XrpcSettings settings = XrpcSettings.builder()
                .application(props.getApplication())
                .serverPort(props.getPort())
                .defaultTimeoutMillis(props.getTimeoutMillis())
                .defaultRetries(props.getRetries())
                .build();
        return XrpcBootstrap.start(settings, registry);
    }

    private Registry buildRegistry(XrpcProperties props) throws Exception {
        return switch (props.getRegistryType()) {
            case "nacos" -> new NacosRegistry(props.getRegistryAddress());
            case "memory" -> new InMemoryRegistry();
            default -> throw new IllegalStateException(
                    "unknown xrpc.registry-type '" + props.getRegistryType() + "' (memory|nacos)");
        };
    }

    @Bean
    public XrpcAnnotationBeanPostProcessor xrpcAnnotationBeanPostProcessor(XrpcBootstrap bootstrap) {
        return new XrpcAnnotationBeanPostProcessor(bootstrap);
    }
}
