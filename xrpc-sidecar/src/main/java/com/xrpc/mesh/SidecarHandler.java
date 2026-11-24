package com.xrpc.mesh;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.extension.Registry;
import com.xrpc.api.extension.Serialization;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.api.spi.ExtensionLoader;
import com.xrpc.cluster.loadbalance.RandomLoadBalance;
import com.xrpc.cluster.router.RouterChain;
import com.xrpc.cluster.router.TagRouter;
import com.xrpc.common.ServiceKey;
import com.xrpc.common.protocol.MessageFrame;
import com.xrpc.common.protocol.MessageType;
import com.xrpc.common.protocol.XrpcRequest;
import com.xrpc.core.consumer.ServiceDirectory;
import com.xrpc.remoting.client.XrpcClient;
import com.xrpc.remoting.server.ServerHandler;
import io.netty.channel.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sidecar data plane: subscribe a service on first sight, route with the same
 * TagRouter/LB as in-process consumers, then forward the request body BYTES
 * unchanged (no extra serialization) with a fresh requestId; map the provider
 * response back to the caller's requestId.
 */
public final class SidecarHandler implements ServerHandler {

    private static final Logger log = LoggerFactory.getLogger(SidecarHandler.class);

    private final Registry registry;
    private final XrpcClient client = new XrpcClient();
    private final RouterChain routerChain = new RouterChain().addRouter(new TagRouter());
    private final LoadBalance loadBalance = new RandomLoadBalance();
    private final Map<Byte, Serialization> serializations = new HashMap<>();
    private final ConcurrentHashMap<String, ServiceDirectory> directories = new ConcurrentHashMap<>();
    private final AtomicLong forwarded = new AtomicLong();

    public SidecarHandler(Registry registry) {
        this.registry = registry;
        for (Serialization serde : ExtensionLoader.all(Serialization.class)) {
            serializations.putIfAbsent(serde.id(), serde);
        }
    }

    @Override
    public void onFrame(Channel channel, MessageFrame frame) {
        if (frame.type() != MessageType.REQUEST) {
            return;
        }
        Serialization serde = serializations.get(frame.serdeId());
        if (serde == null) {
            log.warn("sidecar drops frame with unknown serde id {}", frame.serdeId());
            return;
        }
        try {
            XrpcRequest request = serde.deserialize(frame.body(), XrpcRequest.class);
            String serviceKey = ServiceKey.build(request.getGroup(),
                    request.getServiceName(), request.getVersion());
            ServiceDirectory directory = directories.computeIfAbsent(serviceKey, key -> {
                try {
                    return ServiceDirectory.subscribe(registry, key);
                } catch (Exception e) {
                    throw new IllegalStateException("sidecar subscribe failed for " + key, e);
                }
            });
            Map<String, String> attachments = request.getAttachments() == null
                    ? Map.of() : request.getAttachments();
            Invocation invocation = new SidecarInvocation(request.getServiceName(),
                    request.getGroup(), request.getVersion(), request.getMethodName(),
                    request.getParameterTypes(), request.getArguments(), attachments);
            List<ServiceInstance> candidates = routerChain.route(directory.instances(), invocation);
            if (candidates.isEmpty()) {
                log.warn("sidecar has no provider for {}", serviceKey);
                return;
            }
            ServiceInstance target = loadBalance.select(candidates, invocation);
            MessageFrame outbound = new MessageFrame(frame.version(), MessageType.REQUEST,
                    frame.serdeId(), frame.flags(), client.nextRequestId(), frame.body());
            MessageFrame response = client.request(target.host(), target.port(), outbound, 3000).get();
            MessageFrame reply = new MessageFrame(response.version(), MessageType.RESPONSE,
                    response.serdeId(), response.flags(), frame.requestId(), response.body());
            channel.writeAndFlush(reply);
            forwarded.incrementAndGet();
        } catch (Exception e) {
            log.warn("sidecar forward failed: {}", e.getMessage());
        }
    }

    /** Number of successfully forwarded calls (diagnostics). */
    public long forwarded() {
        return forwarded.get();
    }

    public void close() {
        directories.values().forEach(ServiceDirectory::close);
        client.close();
    }
}
