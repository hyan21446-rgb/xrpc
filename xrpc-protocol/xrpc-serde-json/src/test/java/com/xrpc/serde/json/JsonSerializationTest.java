package com.xrpc.serde.json;

import com.xrpc.common.protocol.XrpcRequest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonSerializationTest {

    /** Non-final POJO: default typing stamps @class so it round-trips. */
    public static class UserDto {
        private String name;
        private int age;

        public UserDto() {
        }

        public UserDto(String name, int age) {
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

    @Test
    void requestRoundTripKeepsArgumentTypes() throws Exception {
        JsonSerialization serde = new JsonSerialization();
        XrpcRequest req = new XrpcRequest();
        req.setServiceName("DemoService");
        req.setMethodName("submit");
        req.setParameterTypes(new String[]{"java.lang.String", UserDto.class.getName()});
        req.setArguments(new Object[]{"hello", new UserDto("ada", 36)});
        req.setAttachments(Map.of("xrpc.traceId", "t-1"));

        byte[] bytes = serde.serialize(req);
        // readable payload: troubleshooting win
        String json = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(json.contains("DemoService"));
        assertTrue(json.contains("@class"), "non-final POJO carries its type");

        XrpcRequest back = serde.deserialize(bytes, XrpcRequest.class);
        assertEquals("DemoService", back.getServiceName());
        assertArrayEquals(new String[]{"java.lang.String", UserDto.class.getName()},
                back.getParameterTypes());
        assertEquals("hello", back.getArguments()[0]);
        assertInstanceOf(UserDto.class, back.getArguments()[1]);
        assertEquals("ada", ((UserDto) back.getArguments()[1]).getName());
        assertEquals(36, ((UserDto) back.getArguments()[1]).getAge());
    }
}
