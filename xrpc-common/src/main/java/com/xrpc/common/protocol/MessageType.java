package com.xrpc.common.protocol;

/**
 * Frame type stored in the protocol header.
 */
public enum MessageType {

    REQUEST(1),
    RESPONSE(2),
    HEARTBEAT(3);

    private final byte value;

    MessageType(int value) {
        this.value = (byte) value;
    }

    public byte value() {
        return value;
    }

    public static MessageType of(byte value) {
        return switch (value) {
            case 1 -> REQUEST;
            case 2 -> RESPONSE;
            case 3 -> HEARTBEAT;
            default -> null;
        };
    }
}
