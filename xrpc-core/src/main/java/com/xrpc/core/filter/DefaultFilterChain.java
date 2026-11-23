package com.xrpc.core.filter;

import com.xrpc.api.extension.Filter;
import com.xrpc.api.extension.FilterChain;
import com.xrpc.api.invocation.Invocation;

import java.util.List;

/**
 * Immutable linked-chain over an ordered filter list, terminating in the
 * cluster invocation.
 */
public final class DefaultFilterChain implements FilterChain {

    private final List<Filter> filters;
    private final int index;
    private final Terminal terminal;

    /** Terminal action: proceed into the fault-tolerance layer. */
    @FunctionalInterface
    public interface Terminal {

        Object proceed(Invocation invocation) throws Throwable;
    }

    public DefaultFilterChain(List<Filter> filters, Terminal terminal) {
        this(filters, 0, terminal);
    }

    private DefaultFilterChain(List<Filter> filters, int index, Terminal terminal) {
        this.filters = filters;
        this.index = index;
        this.terminal = terminal;
    }

    @Override
    public Object next(Invocation invocation) throws Throwable {
        if (index < filters.size()) {
            Filter filter = filters.get(index);
            return filter.invoke(new DefaultFilterChain(filters, index + 1, terminal), invocation);
        }
        return terminal.proceed(invocation);
    }
}
