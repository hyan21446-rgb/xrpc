package com.xrpc.core.admin;

import java.util.List;
import java.util.Map;

/**
 * Bridge for the starter to feed Micrometer readings into the built-in admin
 * endpoint without core depending on Micrometer. One row per
 * service/method/side/outcome combination.
 */
@FunctionalInterface
public interface MetricsProvider {

    /**
     * Current cumulative snapshot; each row holds keys like
     * {@code service, method, side, outcome, count, meanMs, maxMs}.
     */
    List<Map<String, Object>> snapshot();
}
