package com.xrpc.spring.boot.filter;

import com.xrpc.api.exception.XrpcBizException;
import com.xrpc.api.extension.Filter;
import com.xrpc.api.extension.FilterChain;
import com.xrpc.api.extension.FilterScope;
import com.xrpc.api.invocation.Invocation;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * Micrometer timing per call: {@code xrpc.calls} with tags
 * {@code service / method / side / outcome}. outcome: ok, biz (business
 * exception), error (framework/network/timeout). Registered by the starter
 * when Micrometer is on the classpath.
 */
public final class MetricsFilter implements Filter {

    private final MeterRegistry registry;

    public MetricsFilter(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public FilterScope scope() {
        return FilterScope.BOTH;
    }

    @Override
    public int order() {
        return -80; // right after tracing so outcomes are attributed
    }

    @Override
    public Object invoke(FilterChain chain, Invocation invocation) throws Throwable {
        boolean consumerSide = invocation instanceof com.xrpc.core.consumer.RpcInvocation;
        long start = System.nanoTime();
        String outcome = "ok";
        try {
            return chain.next(invocation);
        } catch (XrpcBizException e) {
            outcome = "biz";
            throw e;
        } catch (Throwable t) {
            outcome = "error";
            throw t;
        } finally {
            timer(invocation, consumerSide, outcome)
                    .record(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS);
        }
    }

    private Timer timer(Invocation invocation, boolean consumerSide, String outcome) {
        return Timer.builder("xrpc.calls")
                .tag("service", invocation.serviceName())
                .tag("method", invocation.methodName())
                .tag("side", consumerSide ? "consumer" : "provider")
                .tag("outcome", outcome)
                .description("xrpc invocation timing")
                .register(registry);
    }
}
