package com.xrpc.cluster.faulttolerance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.api.extension.ClusterInvoker;
import com.xrpc.api.extension.NodeInvoker;
import com.xrpc.api.invocation.Invocation;

import java.util.List;

/**
 * Failfast: one attempt, propagate the failure. Default choice for
 * non-idempotent operations (settlement-style writes).
 */
@SPI("failfast")
public class FailfastClusterInvoker implements ClusterInvoker {

    @Override
    public Object invoke(List<ServiceInstance> candidates, Invocation invocation, NodeInvoker nodeInvoker)
            throws Throwable {
        if (candidates.isEmpty()) {
            throw new XrpcFrameworkException("no provider available for " + invocation.serviceKey());
        }
        return nodeInvoker.invoke(candidates.get(0), invocation);
    }
}
