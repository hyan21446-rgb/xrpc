package com.xrpc.api.extension;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.invocation.Invocation;

import java.util.List;

/**
 * SPI: fault-tolerance policy. Given the routed candidate list, decide how many
 * nodes to try and how to combine their outcomes via the supplied {@link NodeInvoker}.
 *
 * <p>Implementations MUST honour {@link Invocation#idempotent()} before retrying
 * on {@code XrpcTimeoutException}: timeout is not failure, the call may have
 * taken effect.
 */
@SPI("failover")
public interface ClusterInvoker {

    Object invoke(List<ServiceInstance> candidates, Invocation invocation, NodeInvoker nodeInvoker) throws Throwable;
}
