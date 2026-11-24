package com.xrpc.api.invocation;

import java.util.Map;

/**
 * One logical remote call, flowing through filters, cluster and transport.
 * Part of the compat-committed API.
 */
public interface Invocation {

    /** Fully-qualified service interface name. */
    String serviceName();

    String group();

    String version();

    String methodName();

    /** Fully-qualified parameter type names, aligned with {@link #arguments()}. */
    String[] parameterTypes();

    Object[] arguments();

    /** Attachments propagated out-of-band (traceId, auth token, implicit context). */
    Map<String, String> attachments();

    /** Registry/subscription key: {@code group/interface:version} (group omitted when empty). */
    String serviceKey();

    /** Whether the invoked method is annotated {@code @XrpcIdempotent}. */
    boolean idempotent();

    /** Timeout budget for a single attempt, in ms. */
    long timeoutMillis();

    /** Max extra attempts after the first (failover retries). */
    int retries();

    /**
     * Fire-and-forget call: no response is expected and no retry is attempted.
     * Default keeps all existing Invocation implementations source-compatible.
     */
    default boolean oneway() {
        return false;
    }
}
