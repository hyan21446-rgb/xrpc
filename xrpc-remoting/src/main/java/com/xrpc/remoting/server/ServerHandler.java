package com.xrpc.remoting.server;

import com.xrpc.common.protocol.MessageFrame;
import io.netty.channel.Channel;

/**
 * Callback from the transport to the kernel on inbound REQUEST frames. Already
 * invoked on a virtual worker thread by {@code XrpcServer}; implementations
 * may block freely. HEARTBEAT / RESPONSE frames never reach this interface.
 */
public interface ServerHandler {

    /**
     * Handle one request frame and write the response frame back on the same
     * channel. The response MUST reuse the request's requestId and serdeId.
     */
    void onFrame(Channel channel, MessageFrame request);
}
