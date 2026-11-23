package com.xrpc.api.extension;

import com.xrpc.api.invocation.Invocation;

/**
 * Handle to the rest of the filter chain.
 */
public interface FilterChain {

    /** Proceed to the next filter (or the terminal invoker). */
    Object next(Invocation invocation) throws Throwable;
}
