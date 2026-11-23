package com.xrpc.remoting.codec;

import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.MessageType;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CodecRoundTripTest {

    @Test
    void requestFrameRoundTrip() {
        byte[] body = new byte[1024];
        new SecureRandom().nextBytes(body);
        EmbeddedChannel channel = new EmbeddedChannel(new XrpcFrameDecoder(), new XrpcFrameEncoder());

        MessageFrame out = new MessageFrame((byte) 1, MessageType.REQUEST, (byte) 2, (byte) 3, 42L, body);
        channel.writeOutbound(out);

        ByteBuf wire = channel.readOutbound();
        // magic present
        assertEquals((short) 0xC0DE, wire.getShort(0));
        // header + body length
        assertEquals(18 + body.length, wire.readableBytes());

        channel.writeInbound(wire);
        MessageFrame in = channel.readInbound();
        assertEquals(out.version(), in.version());
        assertEquals(out.type(), in.type());
        assertEquals(out.serdeId(), in.serdeId());
        assertEquals(out.flags(), in.flags());
        assertEquals(out.requestId(), in.requestId());
        assertArrayEquals(out.body(), in.body());
        channel.finishAndReleaseAll();
    }

    @Test
    void partialFramesAreBuffered() {
        byte[] body = {9, 8, 7};
        EmbeddedChannel channel = new EmbeddedChannel(new XrpcFrameDecoder());

        MessageFrame frame = new MessageFrame((byte) 1, MessageType.RESPONSE, (byte) 1, (byte) 0, 7L, body);
        ByteBuf wire = Unpooled.buffer();
        // encode manually: header + body
        wire.writeShort(0xC0DE);
        wire.writeByte(1);
        wire.writeByte(MessageType.RESPONSE.value());
        wire.writeByte(1);
        wire.writeByte(0);
        wire.writeLong(7L);
        wire.writeInt(body.length);
        wire.writeBytes(body);

        // feed one byte at a time; decoder must not emit until complete
        while (wire.isReadable()) {
            channel.writeInbound(wire.readRetainedSlice(1));
        }
        MessageFrame decoded = channel.readInbound();
        assertEquals(7L, decoded.requestId());
        assertArrayEquals(body, decoded.body());
        wire.release();
        channel.finishAndReleaseAll();
    }

    @Test
    void emptyBodyRoundTrip() {
        EmbeddedChannel channel = new EmbeddedChannel(new XrpcFrameDecoder(), new XrpcFrameEncoder());
        MessageFrame ping = new MessageFrame((byte) 1, MessageType.HEARTBEAT, (byte) 1, (byte) 0, 0L, new byte[0]);
        channel.writeOutbound(ping);
        ByteBuf wire = channel.readOutbound();
        assertEquals(18, wire.readableBytes());
        channel.writeInbound(wire);
        MessageFrame pong = channel.readInbound();
        assertEquals(MessageType.HEARTBEAT, pong.type());
        assertEquals(0, pong.body().length);
        channel.finishAndReleaseAll();
    }
}
