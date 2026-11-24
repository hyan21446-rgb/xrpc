package com.xrpc.core.consumer;

import com.xrpc.api.XrpcConstants;
import com.xrpc.api.annotation.XrpcMethod;
import com.xrpc.api.context.RpcContext;
import com.xrpc.api.extension.ClusterInvoker;
import com.xrpc.api.extension.NodeInvoker;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.cluster.router.RouterChain;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.core.filter.DefaultFilterChain;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * JDK dynamic proxy handler: turns interface calls into Invocations, resolves
 * the method-level &gt; interface-level &gt; application-level precedence chain,
 * merges implicit context, runs the consumer filter chain, routes the snapshot,
 * then hands off to the fault-tolerance policy.
 */
public final class InvokerInvocationHandler implements InvocationHandler {

    private final Class<?> interfaceClass;
    private final ReferenceConfig config;
    private final XrpcSettings settings;
    private final ServiceDirectory directory;
    private final RouterChain routerChain;
    private final ClusterInvoker cluster;
    private final NodeInvoker nodeInvoker;
    private final List<com.xrpc.api.extension.Filter> filters;
    private final Executor asyncExecutor;

    public InvokerInvocationHandler(Class<?> interfaceClass, ReferenceConfig config, XrpcSettings settings,
                                    ServiceDirectory directory, RouterChain routerChain,
                                    ClusterInvoker cluster, NodeInvoker nodeInvoker,
                                    List<com.xrpc.api.extension.Filter> filters) {
        this(interfaceClass, config, settings, directory, routerChain, cluster, nodeInvoker,
                filters, null);
    }

    public InvokerInvocationHandler(Class<?> interfaceClass, ReferenceConfig config, XrpcSettings settings,
                                    ServiceDirectory directory, RouterChain routerChain,
                                    ClusterInvoker cluster, NodeInvoker nodeInvoker,
                                    List<com.xrpc.api.extension.Filter> filters, Executor asyncExecutor) {
        this.interfaceClass = interfaceClass;
        this.config = config;
        this.settings = settings;
        this.directory = directory;
        this.routerChain = routerChain;
        this.cluster = cluster;
        this.nodeInvoker = nodeInvoker;
        this.filters = filters;
        this.asyncExecutor = asyncExecutor;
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
        String methodName = method.getName();
        Object[] callArgs = args == null ? new Object[0] : args;
        String[] paramTypes = new String[method.getParameterCount()];
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            paramTypes[i] = types[i].getName();
        }
        boolean generic = interfaceClass == com.xrpc.api.generic.GenericService.class
                && "$invoke".equals(methodName);
        if (generic) {
            if (callArgs.length != 3) {
                throw new IllegalArgumentException("$invoke(method, parameterTypes, args) expected");
            }
            methodName = (String) callArgs[0];
            paramTypes = (String[]) callArgs[1];
            callArgs = (Object[]) callArgs[2];
        }

        // precedence: method-level > interface-level (reference config) > application-level (settings)
        XrpcMethod methodConfig = method.getAnnotation(XrpcMethod.class);
        Map<String, String> attachments = new HashMap<>(RpcContext.getContext().attachments());
        if (generic) {
            attachments.put("xrpc.generic", "true");
        }
        if (settings.meshEnabled()) {
            attachments.put("xrpc.target-service", directory.serviceKey());
        }
        String lb = pick(methodConfig != null ? methodConfig.loadBalance() : "",
                config.loadBalance(), settings.defaultLoadBalance());
        if (!lb.isEmpty()) {
            attachments.put(XrpcConstants.ATTACHMENT_KEY_LOADBALANCE, lb);
        }
        long timeout = pickPositive(methodConfig != null ? methodConfig.timeout() : 0,
                config.timeoutMillis(), settings.defaultTimeoutMillis());
        int retries = pickNonNegative(methodConfig != null ? methodConfig.retries() : -1,
                config.retries(), settings.defaultRetries());
        boolean oneway = methodConfig != null && methodConfig.oneway();
        if (oneway) {
            retries = 0;   // fire-and-forget: best effort, never retry
        }
        String group = config.group();
        String version = config.version().isEmpty() ? XrpcConstants.DEFAULT_VERSION : config.version();
        boolean async = method.getReturnType() == CompletableFuture.class;
        if (async) {
            // MDC does not cross threads: freeze the caller's traceId into
            // attachments while still on the calling thread.
            String callerTrace = org.slf4j.MDC.get("xrpc.traceId");
            if (callerTrace != null && !callerTrace.isEmpty()) {
                attachments.put("xrpc.traceId", callerTrace);
            }
        }

        String serviceName = config.serviceName().isEmpty()
                ? interfaceClass.getName() : config.serviceName();
        Invocation invocation = new RpcInvocation(serviceName, group, version,
                methodName, paramTypes, callArgs, attachments,
                method.isAnnotationPresent(com.xrpc.api.annotation.XrpcIdempotent.class),
                timeout, retries, oneway);

        DefaultFilterChain chain = new DefaultFilterChain(filters, inv ->
                cluster.invoke(routerChain.route(directory.instances(), inv), inv, nodeInvoker));
        if (async) {
            if (asyncExecutor == null) {
                throw new IllegalStateException("async call requires an executor: " + method);
            }
            // Whole synchronous governance chain (rate limit, breaker,
            // failover retries, trace, metrics) runs unchanged on a virtual
            // thread; only the JDK proxy boundary is asynchronous.
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return chain.next(invocation);
                } catch (Throwable t) {
                    throw new CompletionException(t);
                }
            }, asyncExecutor).handle((value, ex) -> {
                if (ex == null) {
                    return value;
                }
                Throwable cause = ex instanceof CompletionException && ex.getCause() != null
                        ? ex.getCause() : ex;
                throw new CompletionException(cause);
            });
        }
        return chain.next(invocation);
    }

    private static String pick(String methodLevel, String interfaceLevel, String appLevel) {
        if (methodLevel != null && !methodLevel.isEmpty()) {
            return methodLevel;
        }
        if (interfaceLevel != null && !interfaceLevel.isEmpty()) {
            return interfaceLevel;
        }
        return appLevel == null ? "" : appLevel;
    }

    private static long pickPositive(long methodLevel, long interfaceLevel, long appLevel) {
        if (methodLevel > 0) {
            return methodLevel;
        }
        if (interfaceLevel > 0) {
            return interfaceLevel;
        }
        return appLevel;
    }

    private static int pickNonNegative(int methodLevel, int interfaceLevel, int appLevel) {
        if (methodLevel >= 0) {
            return methodLevel;
        }
        if (interfaceLevel >= 0) {
            return interfaceLevel;
        }
        return appLevel;
    }
}
