package com.xrpc.common.protocol;

import java.util.Arrays;

/**
 * A fully decoded inbound/outbound frame: header fields plus raw body bytes.
 * Body remains opaque at the transport layer; the kernel deserializes it via
 * the {@code Serialization} SPI chosen by {@code serdeId}.
 */
public final class MessageFrame {

    private final byte version;
    private final MessageType type;
    private final byte serdeId;
    private final byte flags;
    private final long requestId;
    private final byte[] body;

    public MessageFrame(byte version, MessageType type, byte serdeId, byte flags, long requestId, byte[] body) {
        this.version = version;
        this.type = type;
        this.serdeId = serdeId;
        this.flags = flags;
        this.requestId = requestId;
        this.body = body == null ? new byte[0] : body;
    }

    public byte version() {
        return version;
    }

    public MessageType type() {
        return type;
    }

    public byte serdeId() {
        return serdeId;
    }

    public byte flags() {
        return flags;
    }

    public long requestId() {
        return requestId;
    }

    public byte[] body() {
        return body;
    }

    public boolean hasFlag(byte flag) {
        return (flags & flag) != 0;
    }

    @Override
    public String toString() {
        return "MessageFrame{type=" + type + ", reqId=" + requestId + ", serde=" + serdeId
                + ", flags=" + flags + ", bodyLen=" + body.length + '}';
    }
}
