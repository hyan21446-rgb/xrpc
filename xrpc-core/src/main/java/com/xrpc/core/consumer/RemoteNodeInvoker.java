package com.xrpc.core.consumer;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.exception.XrpcBizException;
import com.xrpc.api.exception.XrpcException;
import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.api.exception.XrpcNetworkException;
import com.xrpc.api.exception.XrpcTimeoutException;
import com.xrpc.api.extension.NodeInvoker;
import com.xrpc.api.extension.Serialization;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.MessageType;
import com.xrpc.common.protocol.ProtocolConstants;
import com.xrpc.common.protocol.ResponseCode;
import com.xrpc.common.protocol.XrpcRequest;
import com.xrpc.common.protocol.XrpcResponse;
import com.xrpc.remoting.client.XrpcClient;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/**
 * One attempt against one node: build/serialize the request, ride the pooled
 * channel, decode the response frame into a value or the typed exception of
 * the retry-semantics contract.
 */
public final class RemoteNodeInvoker implements NodeInvoker {

    private final XrpcClient client;
    private final Serialization serialization;
    private final java.util.Map<Byte, Serialization> serializationsById;

    public RemoteNodeInvoker(XrpcClient client, Serialization serialization) {
        this(client, serialization, java.util.Map.of(serialization.id(), serialization));
    }

    public RemoteNodeInvoker(XrpcClient client, Serialization serialization,
                             java.util.Map<Byte, Serialization> serializationsById) {
        this.client = client;
        this.serialization = serialization;
        this.serializationsById = serializationsById;
    }

    @Override
    public Object invoke(ServiceInstance target, Invocation invocation) throws Throwable {
        com.xrpc.api.common.ActiveCalls.begin(target.instanceId());
        try {
            return doInvoke(target, invocation);
        } finally {
            com.xrpc.api.common.ActiveCalls.end(target.instanceId());
        }
    }

    private Object doInvoke(ServiceInstance target, Invocation invocation) throws Throwable {
        XrpcRequest request = toRequest(invocation);
        byte[] body;
        try {
            body = serialization.serialize(request);
        } catch (IOException e) {
            throw new XrpcFrameworkException("request serialization failed", e);
        }
        byte flags = request.getAttachments() != null && !request.getAttachments().isEmpty()
                ? ProtocolConstants.FLAG_ATTACHMENTS : 0;
        if (invocation.oneway()) {
            flags |= ProtocolConstants.FLAG_ONEWAY;
        }
        MessageFrame frame = new MessageFrame(ProtocolConstants.CURRENT_VERSION, MessageType.REQUEST,
                serialization.id(), flags, client.nextRequestId(), body);

        if (invocation.oneway()) {
            client.send(target.host(), target.port(), frame, invocation.timeoutMillis());
            return null;   // no response, no retries (retries forced to 0 upstream)
        }

        MessageFrame responseFrame;
        try {
            // blocking join; cheap park under virtual threads
            responseFrame = client.request(target.host(), target.port(), frame,
                    invocation.timeoutMillis()).get();
        } catch (ExecutionException e) {
            throw e.getCause();
        } catch (Exception e) {
            throw new XrpcNetworkException("transport failure to " + target.address(), e);
        }

        XrpcResponse response;
        try {
            Serialization decoder = serializationsById.getOrDefault(
                    responseFrame.serdeId(), serialization);
            response = decoder.deserialize(responseFrame.body(), XrpcResponse.class);
        } catch (IOException e) {
            throw new XrpcFrameworkException("response deserialization failed", e);
        }
        return interpret(response);
    }

    private Object interpret(XrpcResponse response) {
        ResponseCode code = ResponseCode.of(response.getCode());
        if (code == null) {
            throw new XrpcFrameworkException("unknown response code " + response.getCode());
        }
        return switch (code) {
            case OK -> response.getData();
            case BIZ_ERROR -> throw new XrpcBizException(response.getMessage());
            case TIMEOUT -> throw new XrpcTimeoutException(response.getMessage());
            case NETWORK -> throw new XrpcNetworkException(response.getMessage());
            default -> throw new XrpcFrameworkException(response.getMessage());
        };
    }

    private XrpcRequest toRequest(Invocation invocation) {
        XrpcRequest request = new XrpcRequest();
        request.setServiceName(invocation.serviceName());
        request.setGroup(invocation.group());
        request.setVersion(invocation.version());
        request.setMethodName(invocation.methodName());
        request.setParameterTypes(invocation.parameterTypes());
        request.setArguments(invocation.arguments());
        Map<String, String> attachments = invocation.attachments();
        request.setAttachments(attachments.isEmpty() ? null : attachments);
        return request;
    }
}
