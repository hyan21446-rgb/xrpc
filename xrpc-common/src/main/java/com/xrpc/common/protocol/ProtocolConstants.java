package com.xrpc.common.protocol;

/**
 * Wire protocol constants. Header layout (18 bytes, big-endian):
 *
 * <pre>
 * | magic(2B)=0xC0DE | ver(1B) | type(1B) | serde(1B) | flags(1B) | requestId(8B) | bodyLen(4B) | body(N) |
 * </pre>
 */
public final class ProtocolConstants {

    public static final short MAGIC = (short) 0xC0DE;
    public static final int HEADER_SIZE = 2 + 1 + 1 + 1 + 1 + 8 + 4;

    public static final byte CURRENT_VERSION = 1;

    // flags bits
    public static final byte FLAG_ONEWAY = 0x01;
    public static final byte FLAG_ATTACHMENTS = 0x02;

    public static final int MAX_FRAME_SIZE = 16 * 1024 * 1024;

    private ProtocolConstants() {
    }
}
