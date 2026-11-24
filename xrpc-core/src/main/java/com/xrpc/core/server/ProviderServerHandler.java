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
    private final java.util.Map<Byte, Serialization> serializationsById;
    private final List<Filter> filters;
    private final java.util.concurrent.atomic.AtomicLong inflight = new java.util.concurrent.atomic.AtomicLong();

    public ProviderServerHandler(ServiceRepository repository, Serialization serialization,
                                 List<Filter> filters) {
        this(repository, serialization, java.util.Map.of(serialization.id(), serialization), filters);
    }

    public ProviderServerHandler(ServiceRepository repository, Serialization serialization,
                                 java.util.Map<Byte, Serialization> serializationsById,
                                 List<Filter> filters) {
        this.repository = repository;
        this.serialization = serialization;
        this.serializationsById = serializationsById;
        this.filters = filters.stream()
                .filter(f -> f.scope() == FilterScope.PROVIDER || f.scope() == FilterScope.BOTH)
                .sorted(Comparator.comparingInt(Filter::order))
                .toList();
    }

    @Override
    public void onFrame(Channel channel, MessageFrame request) {
        inflight.incrementAndGet();
        Serialization serde = serializationsById.get(request.serdeId());
        try {
            XrpcResponse response;
            try {
                if (serde == null) {
                    response = XrpcResponse.error(ResponseCode.SERIALIZE_ERROR,
                            "unknown serde id " + Byte.toUnsignedInt(request.serdeId()));
                } else {
                    XrpcRequest req = serde.deserialize(request.body(), XrpcRequest.class);
                    response = dispatch(req);
                }
            } catch (RejectionException e) {
                response = XrpcResponse.error(e.responseCode(), String.valueOf(e.getMessage()));
            } catch (Throwable t) {
                log.warn("request {} rejected: {}", request.requestId(), t.getMessage());
                response = XrpcResponse.error(ResponseCode.SERIALIZE_ERROR, String.valueOf(t.getMessage()));
            }
            if (request.hasFlag(ProtocolConstants.FLAG_ONEWAY)) {
                if (response.getCode() != ResponseCode.OK.value()) {
                    log.warn("oneway request {} failed on provider: {}", request.requestId(),
                            response.getMessage());
                }
                return;   // fire-and-forget: no response frame
            }
            // Serialize with the SAME serde the request used; the response
            // header advertises it so异构 consumers can pick the right decoder.
            writeResponse(channel, request, response, serde == null ? serialization : serde);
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

    /** Resolve HTTP/JSON parameter types by name + arity (unique match only). */
    public String[] resolveParameterTypes(String serviceKey, String methodName, int argCount) {
        ServiceRepository.ServiceEntry entry = repository.find(serviceKey);
        if (entry == null) {
            return null;
        }
        List<java.lang.reflect.Method> matches = entry.methods().values().stream()
                .map(ServiceRepository.MethodEntry::method)
                .filter(m -> m.getName().equals(methodName) && m.getParameterCount() == argCount)
                .toList();
        if (matches.size() != 1) {
            return null;   // not found or overloaded
        }
        return java.util.Arrays.stream(matches.get(0).getParameterTypes())
                .map(Class::getName).toArray(String[]::new);
    }

    /** HTTP/JSON protocol entry: same filter chain and reflective dispatch. */
    public XrpcResponse dispatch(XrpcRequest req) throws Throwable {
        String serviceKey = ServiceKey.build(req.getGroup(), req.getServiceName(), req.getVersion());
        ServiceRepository.MethodEntry method = repository.findMethod(serviceKey,
                req.getMethodName(), req.getParameterTypes());
        if (method == null) {
            return XrpcResponse.error(ResponseCode.SERVICE_NOT_FOUND,
                    "service " + serviceKey + " method " + req.getMethodName() + " not found");
        }
        java.util.Map<String, String> attachments =
                req.getAttachments() == null ? java.util.Map.of() : req.getAttachments();
        boolean generic = "true".equals(attachments.get("xrpc.generic"));
        Object[] arguments = generic
                ? com.xrpc.core.generic.PojoGeneralizer.ungeneralize(
                        req.getArguments(), method.method().getParameterTypes())
                : req.getArguments();
        ProviderInvocation invocation = new ProviderInvocation(
                req.getServiceName(), req.getGroup(), req.getVersion(), req.getMethodName(),
                req.getParameterTypes(), arguments, attachments,
                method.idempotent(), 0, 0);
        RpcContext ctx = RpcContext.getContext();
        try {
            invocation.attachments().forEach(ctx::setAttachment);
            DefaultFilterChain chain = new DefaultFilterChain(filters, inv -> {
                try {
                    Object result = method.method().invoke(
                            repository.find(serviceKey).impl(), inv.arguments());
                    if (generic) {
                        result = com.xrpc.core.generic.PojoGeneralizer.generalize(result);
                    }
                    // Async API: the provider implementation also declares a
                    // CompletableFuture return type. Await it here on the
                    // virtual thread and send the VALUE, never the future.
                    if (result instanceof java.util.concurrent.CompletableFuture<?> cf) {
                        try {
                            result = cf.get(60, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (java.util.concurrent.ExecutionException e) {
                            throw new InvocationTargetException(e.getCause());
                        } catch (java.util.concurrent.TimeoutException e) {
                            throw new InvocationTargetException(
                                    new IllegalStateException("provider async result timeout", e));
                        }
                    }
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

    private void writeResponse(Channel channel, MessageFrame request, XrpcResponse response,
                               Serialization serde) {
        try {
            byte[] body = serde.serialize(response);
            MessageFrame frame = new MessageFrame(ProtocolConstants.CURRENT_VERSION, MessageType.RESPONSE,
                    serde.id(), (byte) 0, request.requestId(), body);
            channel.writeAndFlush(frame);
        } catch (Exception e) {
            log.error("failed to encode response for request {}", request.requestId(), e);
        }
    }
}
