package com.xrpc.api.extension;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.invocation.Invocation;

import java.util.List;

/**
 * SPI: pick one instance from the routed candidate list.
 */
@SPI("random")
public interface LoadBalance {

    ServiceInstance select(List<ServiceInstance> candidates, Invocation invocation);
}
