package com.xrpc.core.server;

import com.xrpc.api.context.RpcContext;
import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.api.extension.Serialization;
import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.MessageType;
import com.xrpc.common.protocol.ProtocolConstants;
import com.xrpc.common.protocol.ResponseCode;
import com.xrpc.common.protocol.XrpcRequest;
import com.xrpc.common.protocol.XrpcResponse;
import com.xrpc.common.ServiceKey;
import com.xrpc.remoting.server.ServerHandler;
import io.netty.channel.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;

/**
 * Provider-side kernel: frame -> XrpcRequest -> reflective dispatch -> response
 * frame on the same channel. Business exceptions are reported as BIZ_ERROR
 * (never retried by consumers); framework errors carry their own codes.
 */
public final class ProviderServerHandler implements ServerHandler {

    private static final Logger log = LoggerFactory.getLogger(ProviderServerHandler.class);

    private final ServiceRepository repository;
    private final Serialization serialization;

    public ProviderServerHandler(ServiceRepository repository, Serialization serialization) {
        this.repository = repository;
        this.serialization = serialization;
    }

    @Override
    public void onFrame(Channel channel, MessageFrame request) {
        XrpcResponse response;
        try {
            XrpcRequest req = serialization.deserialize(request.body(), XrpcRequest.class);
            response = dispatch(req);
        } catch (Throwable t) {
            log.warn("request {} rejected: {}", request.requestId(), t.getMessage());
            response = XrpcResponse.error(ResponseCode.SERIALIZE_ERROR, String.valueOf(t.getMessage()));
        }
        writeResponse(channel, request, response);
    }

    private XrpcResponse dispatch(XrpcRequest req) {
        String serviceKey = ServiceKey.build(req.getGroup(), req.getServiceName(), req.getVersion());
        ServiceRepository.MethodEntry method = repository.findMethod(serviceKey,
                req.getMethodName(), req.getParameterTypes());
        if (method == null) {
            return XrpcResponse.error(ResponseCode.SERVICE_NOT_FOUND,
                    "service " + serviceKey + " method " + req.getMethodName() + " not found");
        }
        RpcContext ctx = RpcContext.getContext();
        try {
            if (req.getAttachments() != null) {
                req.getAttachments().forEach(ctx::setAttachment);
            }
            Object result = method.method().invoke(repository.find(serviceKey).impl(), req.getArguments());
            return XrpcResponse.ok(result);
        } catch (InvocationTargetException e) {
            // business exception: message carries target exception class + message
            Throwable target = e.getTargetException();
            return XrpcResponse.error(ResponseCode.BIZ_ERROR,
                    target.getClass().getName() + ": " + target.getMessage());
        } catch (Throwable t) {
            return XrpcResponse.error(ResponseCode.BAD_REQUEST, String.valueOf(t.getMessage()));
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
