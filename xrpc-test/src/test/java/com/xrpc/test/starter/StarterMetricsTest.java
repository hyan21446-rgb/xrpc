package com.xrpc.test.starter;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

import com.xrpc.api.annotation.XrpcReference;
import com.xrpc.api.annotation.XrpcService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Metrics wiring: with Micrometer present, every RPC lands in
 * {@code xrpc.calls} tagged by service/method/side/outcome.
 */
@SpringBootTest(classes = {StarterTestConfig.class,
        StarterMetricsTest.MetricsBeans.class,
        StarterMetricsTest.MetricsServiceImpl.class,
        StarterMetricsTest.MetricsClient.class},
        properties = {"xrpc.registry-type=memory", "xrpc.port=0"})
class StarterMetricsTest {

    /** Only this test registers a MeterRegistry, so only it exercises MetricsFilter. */
    @Configuration
    static class MetricsBeans {

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    public interface MetricsService {
        String ping();
    }

    @Component
    @XrpcService
    static class MetricsServiceImpl implements MetricsService {
        @Override
        public String ping() {
            return "pong";
        }
    }

    @Component
    static class MetricsClient {

        @XrpcReference
        private MetricsService service;

        String call() {
            return service.ping();
        }
    }

    @Autowired
    private MetricsClient client;

    @Autowired
    private MeterRegistry registry;

    @Test
    void callsAreTimedWithOutcomeTags() {
        assertEquals("pong", client.call());
        assertEquals("pong", client.call());

        assertEquals(2, registry.get("xrpc.calls")
                .tag("side", "consumer").tag("outcome", "ok").timer().count());
        assertEquals(2, registry.get("xrpc.calls")
                .tag("side", "provider").tag("outcome", "ok").timer().count());
        assertTrue(registry.get("xrpc.calls")
                .tag("side", "consumer").tag("outcome", "ok").timer()
                .totalTime(java.util.concurrent.TimeUnit.NANOSECONDS) >= 0);
    }
}
