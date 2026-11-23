package com.xrpc.core.filter;

import com.xrpc.api.extension.Filter;
import com.xrpc.api.extension.FilterChain;
import com.xrpc.api.extension.FilterScope;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.core.fault.RejectionException;
import com.xrpc.common.protocol.ResponseCode;

import java.util.function.Supplier;

/**
 * Provider-side token gate: rejects calls whose {@code xrpc.token} attachment
 * does not match the expected value. The expected token comes from a supplier
 * so it can be rotated via dynamic config without restart.
 */
public final class TokenAuthFilter implements Filter {

    public static final String TOKEN_KEY = "xrpc.token";

    private final Supplier<String> expectedToken;

    public TokenAuthFilter(Supplier<String> expectedToken) {
        this.expectedToken = expectedToken;
    }

    @Override
    public FilterScope scope() {
        return FilterScope.PROVIDER;
    }

    @Override
    public int order() {
        return -90; // identity first, before rate limiting spends budget on strangers
    }

    @Override
    public Object invoke(FilterChain chain, Invocation invocation) throws Throwable {
        String expected = expectedToken.get();
        if (expected != null && !expected.isEmpty()) {
            String provided = invocation.attachments().get(TOKEN_KEY);
            if (provided == null || !expected.equals(provided)) {
                throw new RejectionException(ResponseCode.UNAUTHORIZED,
                        "unauthorized call to " + invocation.serviceKey());
            }
        }
        return chain.next(invocation);
    }
}
