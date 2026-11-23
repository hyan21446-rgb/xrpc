package com.xrpc.remoting.codec;

import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.MessageType;
import com.xrpc.common.protocol.ProtocolConstants;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.TooLongFrameException;
import io.netty.handler.codec.ByteToMessageDecoder;

import java.util.List;

/**
 * Turns the byte stream into {@link MessageFrame}s. Validates magic on every
 * candidate header (drops misrouted/non-xrpc traffic fast) and guards against
 * hostile bodyLen before buffering.
 */
public class XrpcFrameDecoder extends ByteToMessageDecoder {

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (in.readableBytes() < ProtocolConstants.HEADER_SIZE) {
            return;
        }
        in.markReaderIndex();
        short magic = in.readShort();
        if (magic != ProtocolConstants.MAGIC) {
            throw new DecoderException("bad magic " + Integer.toHexString(magic & 0xFFFF)
                    + " from " + ctx.channel().remoteAddress());
        }
        byte version = in.readByte();
        byte type = in.readByte();
        byte serdeId = in.readByte();
        byte flags = in.readByte();
        long requestId = in.readLong();
        int bodyLen = in.readInt();
        if (bodyLen < 0 || bodyLen > ProtocolConstants.MAX_FRAME_SIZE) {
            throw new TooLongFrameException("illegal bodyLen " + bodyLen);
        }
        if (in.readableBytes() < bodyLen) {
            in.resetReaderIndex();
            return;
        }
        byte[] body = new byte[bodyLen];
        in.readBytes(body);
        MessageType typeEnum = MessageType.of(type);
        if (typeEnum == null) {
            throw new DecoderException("unknown frame type " + type);
        }
        out.add(new MessageFrame(version, typeEnum, serdeId, flags, requestId, body));
    }
}
