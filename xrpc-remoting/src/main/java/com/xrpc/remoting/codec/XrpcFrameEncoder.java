package com.xrpc.remoting.codec;

import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.ProtocolConstants;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;

/**
 * Serializes a {@link MessageFrame} onto the wire (body stays opaque bytes).
 */
public class XrpcFrameEncoder extends MessageToByteEncoder<MessageFrame> {

    @Override
    protected void encode(ChannelHandlerContext ctx, MessageFrame frame, ByteBuf out) {
        out.writeShort(ProtocolConstants.MAGIC & 0xFFFF);
        out.writeByte(frame.version());
        out.writeByte(frame.type().value());
        out.writeByte(frame.serdeId());
        out.writeByte(frame.flags());
        out.writeLong(frame.requestId());
        int bodyLen = frame.body().length;
        out.writeInt(bodyLen);
        if (bodyLen > 0) {
            out.writeBytes(frame.body());
        }
    }
}
