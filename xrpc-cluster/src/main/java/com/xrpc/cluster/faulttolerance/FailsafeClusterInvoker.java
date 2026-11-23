package com.xrpc.cluster.faulttolerance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.ClusterInvoker;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.extension.NodeInvoker;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.api.spi.ExtensionLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Failsafe: swallow failures and return null. For non-critical side calls
 * (metrics reporting, log writing). Errors are logged, never propagated.
 */
@SPI("failsafe")
public class FailsafeClusterInvoker implements ClusterInvoker {

    private static final Logger log = LoggerFactory.getLogger(FailsafeClusterInvoker.class);

    @Override
    public Object invoke(List<ServiceInstance> candidates, Invocation invocation, NodeInvoker nodeInvoker) {
        if (candidates.isEmpty()) {
            log.warn("failsafe: no provider for {}", invocation.serviceKey());
            return null;
        }
        try {
            ServiceInstance target = ExtensionLoader.getDefault(LoadBalance.class)
                    .select(candidates, invocation);
            return nodeInvoker.invoke(target, invocation);
        } catch (Throwable t) {
            log.warn("failsafe: swallowed {} for {}.{}: {}",
                    t.getClass().getSimpleName(), invocation.serviceName(),
                    invocation.methodName(), t.getMessage());
            return null;
        }
    }
}
