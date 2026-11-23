package com.xrpc.core.consumer;

import com.xrpc.api.XrpcConstants;
import com.xrpc.api.context.RpcContext;
import com.xrpc.api.extension.ClusterInvoker;
import com.xrpc.api.extension.NodeInvoker;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.core.filter.DefaultFilterChain;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JDK dynamic proxy handler: turns interface calls into Invocations, merges
 * implicit context, runs the consumer filter chain, then hands off to the
 * fault-tolerance policy with the live directory snapshot.
 */
public final class InvokerInvocationHandler implements InvocationHandler {
    private final Class<?> interfaceClass;
    private final ReferenceConfig config;
    private final XrpcSettings settings;
    private final ServiceDirectory directory;
    private final ClusterInvoker cluster;
    private final NodeInvoker nodeInvoker;
    private final List<com.xrpc.api.extension.Filter> filters;

    public InvokerInvocationHandler(Class<?> interfaceClass, ReferenceConfig config, XrpcSettings settings,
                             ServiceDirectory directory, ClusterInvoker cluster, NodeInvoker nodeInvoker,
                             List<com.xrpc.api.extension.Filter> filters) {
        this.interfaceClass = interfaceClass;
        this.config = config;
        this.settings = settings;
        this.directory = directory;
        this.cluster = cluster;
        this.nodeInvoker = nodeInvoker;
        this.filters = filters;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if (method.getDeclaringClass() == Object.class) {
            switch (name) {
                case "toString" -> {
                    return "xrpc-proxy(" + interfaceClass.getName() + ")";
                }
                case "hashCode" -> {
                    return System.identityHashCode(proxy);
                }
                case "equals" -> {
                    return proxy == args[0];
                }
                default -> {
                    return null;
                }
            }
        }
        String[] paramTypes = new String[method.getParameterCount()];
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            paramTypes[i] = types[i].getName();
        }

        Map<String, String> attachments = new HashMap<>(RpcContext.getContext().attachments());
        String lb = !config.loadBalance().isEmpty() ? config.loadBalance() : settings.defaultLoadBalance();
        if (!lb.isEmpty()) {
            attachments.put(XrpcConstants.ATTACHMENT_KEY_LOADBALANCE, lb);
        }

        long timeout = config.timeoutMillis() > 0 ? config.timeoutMillis() : settings.defaultTimeoutMillis();
        int retries = config.retries() >= 0 ? config.retries() : settings.defaultRetries();
        String group = config.group().isEmpty() ? "" : config.group();
        String version = config.version().isEmpty() ? XrpcConstants.DEFAULT_VERSION : config.version();

        Invocation invocation = new RpcInvocation(interfaceClass.getName(), group, version,
                method.getName(), paramTypes, args == null ? new Object[0] : args, attachments,
                method.isAnnotationPresent(com.xrpc.api.annotation.XrpcIdempotent.class),
                timeout, retries);

        DefaultFilterChain chain = new DefaultFilterChain(filters, inv ->
                cluster.invoke(directory.instances(), inv, nodeInvoker));
        return chain.next(invocation);
    }
}
