package com.xrpc.api.extension;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.invocation.Invocation;

/**
 * Executes exactly one attempt against one target node. Supplied by the kernel;
 * fault-tolerance policies compose it (retry / fork / failfast).
 */
public interface NodeInvoker {

    Object invoke(ServiceInstance target, Invocation invocation) throws Throwable;
}
