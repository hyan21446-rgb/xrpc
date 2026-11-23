package com.xrpc.api.extension;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.invocation.Invocation;

import java.util.List;

/**
 * SPI (6th extension point, opened incrementally per ADR D1): narrows the
 * instance snapshot before load balancing. Routers compose sequentially; each
 * one may drop instances but MUST NOT invent new ones.
 */
@SPI("condition")
public interface Router {

    /**
     * Filter candidates for this invocation. Returning an empty list means
     * "no eligible node" and surfaces as a framework error upstream.
     */
    List<ServiceInstance> route(List<ServiceInstance> instances, Invocation invocation);
}
