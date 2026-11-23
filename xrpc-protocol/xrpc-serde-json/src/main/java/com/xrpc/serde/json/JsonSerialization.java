package com.xrpc.serde.json;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import com.xrpc.api.annotation.SPI;
import com.xrpc.api.extension.Serialization;

import java.io.IOException;

/**
 * JSON serde (serdeId=3): readable payloads for troubleshooting and
 * cross-language friendliness. Heavier and slower than hessian - pick per
 * service.
 *
 * <p>Default typing is enabled for NON_FINAL types: {@code Object[]} call
 * arguments and response values carry an {@code @class} property so POJOs
 * survive the round trip (plain Jackson would hand back LinkedHashMaps and
 * break reflective dispatch). Final types (String, Integer, ...) pay no
 * overhead. Consequence: argument/response classes must be non-final POJOs
 * with a no-arg constructor - use hessian when in doubt.
 */
@SPI("json")
public final class JsonSerialization implements Serialization {

    private final ObjectMapper mapper = JsonMapper.builder()
            .activateDefaultTyping(
                    BasicPolymorphicTypeValidator.builder().allowIfBaseType(Object.class).build(),
                    ObjectMapper.DefaultTyping.NON_FINAL,
                    JsonTypeInfo.As.PROPERTY)
            // derived read-only properties (e.g. XrpcResponse.isOk -> "ok") round-trip safely
            .disable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    @Override
    public byte id() {
        return 3;
    }

    @Override
    public String name() {
        return "json";
    }

    @Override
    public byte[] serialize(Object obj) throws IOException {
        return mapper.writeValueAsBytes(obj);
    }

    @Override
    public <T> T deserialize(byte[] data, Class<T> type) throws IOException {
        return mapper.readValue(data, type);
    }
}
