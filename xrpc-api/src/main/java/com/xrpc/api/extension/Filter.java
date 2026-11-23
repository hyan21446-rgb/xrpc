package com.xrpc.api.extension;

import com.xrpc.api.invocation.Invocation;

/**
 * SPI: interceptor applied before/after the call on consumer and/or provider side.
 * Filters form an ordered chain; {@link #order()} ascending defines position.
 */
public interface Filter {

    default FilterScope scope() {
        return FilterScope.BOTH;
    }

    default int order() {
        return 0;
    }

    Object invoke(FilterChain chain, Invocation invocation) throws Throwable;
}
