package com.xrpc.test;

import com.xrpc.api.annotation.XrpcReference;
import com.xrpc.api.annotation.XrpcService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Component;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the Spring Boot starter path: @XrpcService export + @XrpcReference
 * injection over the in-memory registry (local mode, no external dependencies).
 */
@SpringBootTest(classes = {StarterAnnotationFlowTest.App.class,
        StarterAnnotationFlowTest.GreeterServiceImpl.class,
        StarterAnnotationFlowTest.GreeterClient.class},
        properties = {"xrpc.registry-type=memory", "xrpc.port=0"})
class StarterAnnotationFlowTest {

    @AutoConfiguration
    @Import(com.xrpc.spring.boot.XrpcAutoConfiguration.class)
    static class App {
    }

    public interface GreeterService {
        String greet(String name);
    }

    @Component
    @XrpcService
    static class GreeterServiceImpl implements GreeterService {
        @Override
        public String greet(String name) {
            return "hello, " + name;
        }
    }

    @Component
    static class GreeterClient {

        @XrpcReference
        private GreeterService greeter;

        String welcome(String name) {
            return greeter.greet(name);
        }
    }

    @Autowired
    private GreeterClient client;

    @Test
    void annotatedReferenceCallsAnnotatedService() {
        assertEquals("hello, starter", client.welcome("starter"));
    }
}
