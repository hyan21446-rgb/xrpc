package com.xrpc.remoting.client;

import com.xrpc.api.exception.XrpcNetworkException;
import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.MessageType;
import com.xrpc.common.protocol.ProtocolConstants;
import com.xrpc.remoting.codec.XrpcFrameDecoder;
import com.xrpc.remoting.codec.XrpcFrameEncoder;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.AttributeKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Consumer-side transport: one pooled channel per target address, request-
 * response correlation via {@link ChannelSession}, heartbeat keep-alive on
 * read-idle, automatic reconnect on next use after channel death.
 */
public final class XrpcClient implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(XrpcClient.class);

    /** Send a heartbeat when nothing was received for this long. */
    static final int READER_IDLE_SECONDS = 30;

    static final AttributeKey<ChannelSession> SESSION = AttributeKey.valueOf("xrpc.session");

    private final NioEventLoopGroup group = new NioEventLoopGroup();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "xrpc-client-scheduler");
        t.setDaemon(true);
        return t;
    });
    private final AtomicLong requestIdGen = new AtomicLong(1);
    private final ConcurrentHashMap<String, ChannelFuture> channels = new ConcurrentHashMap<>();

    public long nextRequestId() {
        return requestIdGen.getAndIncrement();
    }

    /** Send a REQUEST frame and await its RESPONSE frame (or timeout). */
    public CompletableFuture<MessageFrame> request(String host, int port, MessageFrame frame, long timeoutMillis) {
        Channel channel = acquire(host, port);
        ChannelSession session = channel.attr(SESSION).get();
        CompletableFuture<MessageFrame> future =
                session.await(frame.requestId(), timeoutMillis, scheduler);
        channel.writeAndFlush(frame).addListener(write -> {
            if (!write.isSuccess()) {
                session.failRequest(frame.requestId(), new XrpcNetworkException(
                        "write failed to " + host + ":" + port, write.cause()));
            }
        });
        return future;
    }

    /**
     * Fire-and-forget write: no pending response is registered. Only the
     * socket write is awaited — a write failure is the only observable error.
     */
    public void send(String host, int port, MessageFrame frame, long timeoutMillis) {
        Channel channel = acquire(host, port);
        ChannelFuture write = channel.writeAndFlush(frame);
        try {
            write.await(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!write.isSuccess()) {
            throw new com.xrpc.api.exception.XrpcNetworkException(
                    "write failed to " + host + ":" + port, write.cause());
        }
    }

    /** Get-or-create a healthy channel for the address; stale entries are replaced. */
    public Channel acquire(String host, int port) {
        String address = host + ":" + port;
        ChannelFuture future = channels.get(address);
        if (future != null && future.channel().isActive()) {
            return future.channel();
        }
        channels.remove(address, future);
        ChannelFuture connect = doConnect(host, port);
        Channel channel = connect.channel();
        channel.closeFuture().addListener(f -> {
            channels.remove(address, connect);
            ChannelSession session = channel.attr(SESSION).get();
            if (session != null) {
                session.failAll(new XrpcNetworkException("connection to " + address + " closed"));
            }
        });
        ChannelFuture raced = channels.putIfAbsent(address, connect);
        if (raced != null && raced != connect && raced.channel().isActive()) {
            connect.channel().close();
            return raced.channel();
        }
        // block until the TCP connect settles; callers are (virtual) business threads
        connect.awaitUninterruptibly();
        if (!connect.isSuccess()) {
            channels.remove(address, connect);
            channel.close();
            throw new XrpcNetworkException("connect failed to " + address, connect.cause());
        }
        return channel;
    }

    private ChannelFuture doConnect(String host, int port) {
        Bootstrap bootstrap = new Bootstrap()
                .group(group)
                .channel(NioSocketChannel.class)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.attr(SESSION).set(new ChannelSession());
                        ch.pipeline()
                                .addLast("idle", new IdleStateHandler(READER_IDLE_SECONDS, 0, 0, TimeUnit.SECONDS))
                                .addLast("decoder", new XrpcFrameDecoder())
                                .addLast("encoder", new XrpcFrameEncoder())
                                .addLast("handler", new ClientHandler());
                    }
                });
        return bootstrap.connect(host, port);
    }

    @Override
    public void close() {
        for (ChannelFuture f : channels.values()) {
            f.channel().close();
        }
        channels.clear();
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS);
        scheduler.shutdownNow();
        log.info("xrpc client closed");
    }

    /** Resolves RESPONSE frames onto pending futures; keeps the connection alive on read-idle. */
    private static final class ClientHandler extends SimpleChannelInboundHandler<MessageFrame> {

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, MessageFrame frame) {
            ChannelSession session = ctx.channel().attr(SESSION).get();
            if (frame.type() == MessageType.RESPONSE) {
                session.complete(frame.requestId(), frame);
            } else if (frame.type() == MessageType.HEARTBEAT) {
                log.trace("heartbeat reply received");
            }
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
            if (evt instanceof io.netty.handler.timeout.IdleStateEvent evt1
                    && evt1.state() == io.netty.handler.timeout.IdleState.READER_IDLE) {
                long id = 0; // heartbeats need no correlation
                ctx.writeAndFlush(new MessageFrame(ProtocolConstants.CURRENT_VERSION,
                        MessageType.HEARTBEAT, (byte) 1, (byte) 0, id, new byte[0]));
            }
            super.userEventTriggered(ctx, evt);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            ChannelSession session = ctx.channel().attr(SESSION).get();
            if (session != null) {
                session.failAll(new XrpcNetworkException("channel inactive"));
            }
            ctx.fireChannelInactive();
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            log.warn("client channel error: {}", cause.getMessage());
            ctx.close();
        }
    }
}
