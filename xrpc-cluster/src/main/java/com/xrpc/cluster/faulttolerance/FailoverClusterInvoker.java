package com.xrpc.cluster.faulttolerance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.api.exception.XrpcTimeoutException;
import com.xrpc.api.extension.ClusterInvoker;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.extension.NodeInvoker;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.api.spi.ExtensionLoader;
import com.xrpc.api.XrpcConstants;

import java.util.List;

/**
 * Failover: on retryable failure, pick another node and try again, up to
 * {@code retries} extra attempts. Retry policy is the spec's section-8 contract:
 *
 * <ul>
 *   <li>{@code XrpcNetworkException} - known not executed, always retryable</li>
 *   <li>{@code XrpcTimeoutException} - UNCERTAIN outcome, retried only when
 *       {@code invocation.idempotent()} (i.e. {@code @XrpcIdempotent})</li>
 *   <li>everything else - fail fast</li>
 * </ul>
 */
@SPI("failover")
public class FailoverClusterInvoker implements ClusterInvoker {

    @Override
    public Object invoke(List<ServiceInstance> candidates, Invocation invocation, NodeInvoker nodeInvoker)
            throws Throwable {
        if (candidates.isEmpty()) {
            throw new XrpcFrameworkException("no provider available for " + invocation.serviceKey());
        }
        LoadBalance loadBalance = ExtensionLoader.get(LoadBalance.class,
                invocation.attachments().get(XrpcConstants.ATTACHMENT_KEY_LOADBALANCE));

        int maxAttempts = 1 + Math.max(0, invocation.retries());
        Throwable lastFailure = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            ServiceInstance target = loadBalance.select(candidates, invocation);
            try {
                return nodeInvoker.invoke(target, invocation);
            } catch (Throwable t) {
                if (!retryable(t, invocation) || attempt == maxAttempts) {
                    throw t;
                }
                lastFailure = t;
            }
        }
        throw lastFailure;
    }

    private boolean retryable(Throwable t, Invocation invocation) {
        if (t instanceof XrpcTimeoutException) {
            return invocation.idempotent();
        }
        return t instanceof com.xrpc.api.exception.XrpcNetworkException;
    }
}
