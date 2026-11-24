package com.xrpc.core;

import com.xrpc.api.exception.XrpcBizException;
import com.xrpc.api.generic.GenericService;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Generic calls: no shared interface on the consumer, POJOs via generic maps. */
class GenericCallTest {

    public static class User implements Serializable {
        private String name;
        private int age;

        public User() {
        }

        public User(String name, int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public int getAge() {
            return age;
        }
    }

    interface UserService {
        String echo(String msg);

        User create(User user);

        String fail(String msg);
    }

    static class UserServiceImpl implements UserService {
        @Override
        public String echo(String msg) {
            return "echo:" + msg;
        }

        @Override
        public User create(User user) {
            return new User("created:" + user.getName(), user.getAge() + 1);
        }

        @Override
        public String fail(String msg) {
            throw new IllegalArgumentException("generic-boom:" + msg);
        }
    }

    private static GenericService refer(XrpcBootstrap consumer) {
        return consumer.referGeneric(UserService.class.getName(), "1.0.0", ReferenceConfig.create());
    }

    @Test
    void scalarCallNeedsNoInterface() throws Exception {
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            provider.export(UserService.class, new UserServiceImpl(), "", "1.0.0");
            assertEquals("echo:hi", refer(consumer).$invoke("echo",
                    new String[]{"java.lang.String"}, new Object[]{"hi"}));
        }
    }

    @Test
    void pojoArgumentsAndResultsAreMaps() throws Exception {
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            provider.export(UserService.class, new UserServiceImpl(), "", "1.0.0");
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("class", User.class.getName());
            input.put("name", "alice");
            input.put("age", 30);
            Object result = refer(consumer).$invoke("create",
                    new String[]{User.class.getName()}, new Object[]{input});
            assertInstanceOf(Map.class, result);
            @SuppressWarnings("unchecked") Map<String, Object> map = (Map<String, Object>) result;
            assertEquals("created:alice", map.get("name"));
            assertEquals(31, ((Number) map.get("age")).intValue());
            assertTrue(map.containsKey("class"));
        }
    }

    @Test
    void businessExceptionSurvivesGenericPath() throws Exception {
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry());
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), new InMemoryRegistry())) {
            provider.export(UserService.class, new UserServiceImpl(), "", "1.0.0");
            XrpcBizException ex = assertThrows(XrpcBizException.class, () -> refer(consumer)
                    .$invoke("fail", new String[]{"java.lang.String"}, new Object[]{"x"}));
            assertTrue(ex.getMessage().contains("generic-boom:x"));
        }
    }
}
