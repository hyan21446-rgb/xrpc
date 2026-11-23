package com.xrpc.core.server;

import com.xrpc.api.context.RpcContext;
import com.xrpc.api.extension.Filter;
import com.xrpc.api.extension.FilterScope;
import com.xrpc.api.extension.Serialization;
import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.MessageType;
import com.xrpc.common.protocol.ProtocolConstants;
import com.xrpc.common.protocol.ResponseCode;
import com.xrpc.common.protocol.XrpcRequest;
import com.xrpc.common.protocol.XrpcResponse;
import com.xrpc.common.ServiceKey;
import com.xrpc.core.filter.DefaultFilterChain;
import com.xrpc.core.fault.RejectionException;
import com.xrpc.core.invocation.ProviderInvocation;
import com.xrpc.remoting.server.ServerHandler;
import io.netty.channel.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.util.Comparator;
import java.util.List;

/**
 * Provider-side kernel: frame -> XrpcRequest -> provider filter chain ->
 * reflective dispatch -> response frame on the same channel. Business
 * exceptions are reported as BIZ_ERROR (never retried by consumers);
 * governance rejections carry their own codes; framework errors fall back to
 * BAD_REQUEST.
 */
public final class ProviderServerHandler implements ServerHandler {

    private static final Logger log = LoggerFactory.getLogger(ProviderServerHandler.class);

    private final ServiceRepository repository;
    private final Serialization serialization;
    private final List<Filter> filters;
    private final java.util.concurrent.atomic.AtomicLong inflight = new java.util.concurrent.atomic.AtomicLong();

    public ProviderServerHandler(ServiceRepository repository, Serialization serialization,
                                 List<Filter> filters) {
        this.repository = repository;
        this.serialization = serialization;
        this.filters = filters.stream()
                .filter(f -> f.scope() == FilterScope.PROVIDER || f.scope() == FilterScope.BOTH)
                .sorted(Comparator.comparingInt(Filter::order))
                .toList();
    }

    @Override
    public void onFrame(Channel channel, MessageFrame request) {
        inflight.incrementAndGet();
        try {
            XrpcResponse response;
            try {
                XrpcRequest req = serialization.deserialize(request.body(), XrpcRequest.class);
                response = dispatch(req);
            } catch (RejectionException e) {
                response = XrpcResponse.error(e.responseCode(), String.valueOf(e.getMessage()));
            } catch (Throwable t) {
                log.warn("request {} rejected: {}", request.requestId(), t.getMessage());
                response = XrpcResponse.error(ResponseCode.SERIALIZE_ERROR, String.valueOf(t.getMessage()));
            }
            writeResponse(channel, request, response);
        } finally {
            inflight.decrementAndGet();
        }
    }

    public long inflight() {
        return inflight.get();
    }

    /** Graceful-shutdown drain: wait until no request is mid-dispatch (or timeout). */
    public boolean awaitIdle(long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (inflight.get() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        return inflight.get() == 0;
    }

    private XrpcResponse dispatch(XrpcRequest req) throws Throwable {
        String serviceKey = ServiceKey.build(req.getGroup(), req.getServiceName(), req.getVersion());
        ServiceRepository.MethodEntry method = repository.findMethod(serviceKey,
                req.getMethodName(), req.getParameterTypes());
        if (method == null) {
            return XrpcResponse.error(ResponseCode.SERVICE_NOT_FOUND,
                    "service " + serviceKey + " method " + req.getMethodName() + " not found");
        }
        ProviderInvocation invocation = new ProviderInvocation(
                req.getServiceName(), req.getGroup(), req.getVersion(), req.getMethodName(),
                req.getParameterTypes(), req.getArguments(),
                req.getAttachments() == null ? java.util.Map.of() : req.getAttachments(),
                method.idempotent(), 0, 0);
        RpcContext ctx = RpcContext.getContext();
        try {
            invocation.attachments().forEach(ctx::setAttachment);
            DefaultFilterChain chain = new DefaultFilterChain(filters, inv -> {
                try {
                    Object result = method.method().invoke(
                            repository.find(serviceKey).impl(), inv.arguments());
                    return XrpcResponse.ok(result);
                } catch (InvocationTargetException e) {
                    Throwable target = e.getTargetException();
                    return XrpcResponse.error(ResponseCode.BIZ_ERROR,
                            target.getClass().getName() + ": " + target.getMessage());
                }
            });
            return (XrpcResponse) chain.next(invocation);
        } finally {
            RpcContext.removeContext();
        }
    }

    private void writeResponse(Channel channel, MessageFrame request, XrpcResponse response) {
        try {
            byte[] body = serialization.serialize(response);
            MessageFrame frame = new MessageFrame(ProtocolConstants.CURRENT_VERSION, MessageType.RESPONSE,
                    request.serdeId(), (byte) 0, request.requestId(), body);
            channel.writeAndFlush(frame);
        } catch (Exception e) {
            log.error("failed to encode response for request {}", request.requestId(), e);
        }
    }
}
