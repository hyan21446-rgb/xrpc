package com.xrpc.remoting.server;

import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.MessageType;
import com.xrpc.common.protocol.ProtocolConstants;
import com.xrpc.remoting.codec.XrpcFrameDecoder;
import com.xrpc.remoting.codec.XrpcFrameEncoder;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.timeout.IdleStateHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Netty transport server. IO (EventLoopGroups) is isolated from request
 * processing: each REQUEST frame is dispatched onto a fresh virtual thread via
 * {@link ServerHandler}. Supports port 0 for ephemeral test binding.
 */
public final class XrpcServer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(XrpcServer.class);

    /** Close the connection when nothing (request or heartbeat) arrives for this long. */
    static final int READER_IDLE_SECONDS = 90;

    private final int port;
    private final ServerHandler handler;
    private final NioEventLoopGroup boss;
    private final NioEventLoopGroup workers;
    private final ExecutorService bizExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private volatile Channel serverChannel;
    private volatile int boundPort = -1;

    public XrpcServer(int port, ServerHandler handler) {
        this.port = port;
        this.handler = handler;
        this.boss = new NioEventLoopGroup(1);
        this.workers = new NioEventLoopGroup();
    }

    public synchronized void start() throws InterruptedException {
        ServerBootstrap bootstrap = new ServerBootstrap()
                .group(boss, workers)
                .channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline()
                                .addLast("idle", new IdleStateHandler(READER_IDLE_SECONDS, 0, 0, TimeUnit.SECONDS))
                                .addLast("decoder", new XrpcFrameDecoder())
                                .addLast("encoder", new XrpcFrameEncoder())
                                .addLast("dispatch", new DispatchHandler(handler, bizExecutor));
                    }
                });
        serverChannel = bootstrap.bind(port).sync().channel();
        boundPort = ((InetSocketAddress) serverChannel.localAddress()).getPort();
        log.info("xrpc server started on port {}", boundPort);
    }

    /** Actual bound port (useful when constructed with port 0). */
    public int port() {
        return boundPort;
    }

    @Override
    public synchronized void close() {
        if (serverChannel != null) {
            serverChannel.close();
        }
        boss.shutdownGracefully(0, 2, TimeUnit.SECONDS);
        workers.shutdownGracefully(0, 2, TimeUnit.SECONDS);
        bizExecutor.shutdown();
        log.info("xrpc server on port {} closed", boundPort);
    }

    /** Heartbeat handling + version policing + virtual-thread dispatch; protocol framing stays on IO threads. */
    static final class DispatchHandler extends SimpleChannelInboundHandler<MessageFrame> {

        private final ServerHandler delegate;
        private final ExecutorService executor;

        DispatchHandler(ServerHandler delegate, ExecutorService executor) {
            this.delegate = delegate;
            this.executor = executor;
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, MessageFrame frame) {
            switch (frame.type()) {
                case HEARTBEAT -> ctx.writeAndFlush(heartbeatReply(frame));
                case REQUEST -> {
                    if (frame.version() > ProtocolConstants.CURRENT_VERSION) {
                        ctx.writeAndFlush(unsupportedVersion(frame));
                        ctx.close();
                    } else {
                        executor.execute(() -> {
                            try {
                                delegate.onFrame(ctx.channel(), frame);
                            } catch (Throwable t) {
                                log.error("error dispatching request {}", frame.requestId(), t);
                            }
                        });
                    }
                }
                case RESPONSE -> log.warn("unexpected RESPONSE frame on server channel {}", ctx.channel());
            }
        }

        private static MessageFrame heartbeatReply(MessageFrame ping) {
            return new MessageFrame(ProtocolConstants.CURRENT_VERSION, MessageType.HEARTBEAT,
                    ping.serdeId(), (byte) 0, ping.requestId(), new byte[0]);
        }

        private static MessageFrame unsupportedVersion(MessageFrame req) {
            return new MessageFrame(ProtocolConstants.CURRENT_VERSION, MessageType.RESPONSE,
                    req.serdeId(), (byte) 0, req.requestId(), new byte[0]);
            // body-less error frame; kernel-level detail logging happens in Phase 3 metrics
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
            if (evt instanceof io.netty.handler.timeout.IdleStateEvent) {
                log.debug("closing idle channel {}", ctx.channel());
                ctx.close();
            }
            super.userEventTriggered(ctx, evt);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            log.warn("channel {} corrupted: {}", ctx.channel(), cause.getMessage());
            ctx.close();
        }
    }
}
