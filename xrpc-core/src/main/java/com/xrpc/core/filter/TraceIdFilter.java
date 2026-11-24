package com.xrpc.core.filter;

import com.xrpc.api.XrpcConstants;
import com.xrpc.api.context.RpcContext;
import com.xrpc.api.extension.Filter;
import com.xrpc.api.extension.FilterChain;
import com.xrpc.api.extension.FilterScope;
import com.xrpc.api.invocation.Invocation;
import org.slf4j.MDC;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cross-hop tracing with minimal surface: consumer stamps {@code traceId}
 * (propagated when the caller already carries one, e.g. from an inbound RPC or
 * an HTTP gateway) and mirrors it into slf4j MDC for log correlation; the
 * provider side picks it up via attachment restore. No external dependency -
 * teams can swap in a full tracing Filter later.
 */
public final class TraceIdFilter implements Filter {

    public static final String TRACE_ID_KEY = "xrpc.traceId";

    private static final AtomicLong SEQUENCE = new AtomicLong();

    @Override
    public FilterScope scope() {
        return FilterScope.BOTH;
    }

    @Override
    public int order() {
        return -100; // outermost: everything below can log with traceId in MDC
    }

    @Override
    public Object invoke(FilterChain chain, Invocation invocation) throws Throwable {
        boolean consumerSide = invocation instanceof com.xrpc.core.consumer.RpcInvocation;
        Map<String, String> stamped = null;
        if (consumerSide && !invocation.attachments().containsKey(TRACE_ID_KEY)) {
            stamped = new HashMap<>(invocation.attachments());
            stamped.put(TRACE_ID_KEY, nextTraceId());
            invocation = withAttachments(invocation, stamped);
        }
        String previousMdc = MDC.get(TRACE_ID_KEY);
        String traceId = invocation.attachments().get(TRACE_ID_KEY);
        if (traceId != null) {
            MDC.put(TRACE_ID_KEY, traceId);
        }
        try {
            return chain.next(invocation);
        } finally {
            if (previousMdc == null) {
                MDC.remove(TRACE_ID_KEY);
            } else {
                MDC.put(TRACE_ID_KEY, previousMdc);
            }
        }
    }

    private static String nextTraceId() {
        return Long.toHexString(System.currentTimeMillis()) + "-"
                + Long.toHexString(SEQUENCE.incrementAndGet());
    }

    private static Invocation withAttachments(Invocation base, Map<String, String> attachments) {
        return new com.xrpc.core.consumer.RpcInvocation(
                base.serviceName(), base.group(), base.version(), base.methodName(),
                base.parameterTypes(), base.arguments(), attachments,
                base.idempotent(), base.timeoutMillis(), base.retries(), base.oneway());
    }
}
