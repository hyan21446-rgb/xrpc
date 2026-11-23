package com.xrpc.api.extension;

import com.xrpc.api.annotation.SPI;

import java.io.IOException;

/**
 * SPI: payload serialization. The wire body of REQUEST/RESPONSE frames is the
 * serialization of {@code XrpcRequest} / {@code XrpcResponse} models.
 */
@SPI("hessian")
public interface Serialization {

    /** Stable on-wire id stored in the protocol header (1 = hessian, 2 = protobuf reserved). */
    byte id();

    /** SPI name as used in configuration. */
    String name();

    byte[] serialize(Object obj) throws IOException;

    <T> T deserialize(byte[] data, Class<T> type) throws IOException;
}
