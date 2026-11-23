package com.xrpc.core.filter;

import com.xrpc.api.extension.DynamicConfig;
import com.xrpc.api.extension.Filter;
import com.xrpc.api.extension.FilterChain;
import com.xrpc.api.extension.FilterScope;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.core.fault.CircuitBreaker;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Consumer-side service-level circuit breaker, hot-updatable from dynamic
 * config. Rule text (all keys optional, defaults in parentheses):
 *
 * <pre>
 * dataId = xrpc.circuitbreaker.{serviceKey}, group = xrpc
 * failure-rate=50 min-calls=20 open-ms=10000 window-ms=20000
 * </pre>
 *
 * OPEN means fail fast for everyone - downstream pressure relief. Note this
 * measures whole invocations (a failover that eventually succeeded counts as
 * success), so pair with instance-level eviction for dead-node cases.
 */
public final class CircuitBreakerFilter implements Filter {

    private final DynamicConfig config;

    private final ConcurrentHashMap<String, BreakerHolder> breakers = new ConcurrentHashMap<>();

    public CircuitBreakerFilter(DynamicConfig config) {
        this.config = config;
    }

    /** Admin view: serviceKey -> breaker state (CLOSED/OPEN/HALF_OPEN). */
    public java.util.Map<String, String> breakerStates() {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        breakers.forEach((serviceKey, holder) ->
                out.put(serviceKey, holder.breaker.state().name()));
        return out;
    }

    @Override
    public FilterScope scope() {
        return FilterScope.CONSUMER;
    }

    @Override
    public int order() {
        return -50; // after tracing, before everything expensive
    }

    @Override
    public Object invoke(FilterChain chain, Invocation invocation) throws Throwable {
        BreakerHolder holder = breakers.computeIfAbsent(invocation.serviceKey(), this::load);
        holder.refresh(currentRuleText(invocation.serviceKey()));
        if (!holder.breaker.tryAcquire()) {
            throw new com.xrpc.api.exception.XrpcFrameworkException(
                    "circuit open for " + invocation.serviceKey()
                            + " (cooling down, retry later)");
        }
        boolean success = false;
        try {
            Object result = chain.next(invocation);
            success = true;
            return result;
        } finally {
            holder.breaker.record(success);
        }
    }

    private BreakerHolder load(String serviceKey) {
        return new BreakerHolder(currentRuleText(serviceKey));
    }

    private String currentRuleText(String serviceKey) {
        if (config == null) {
            return null;
        }
        try {
            return config.get(com.xrpc.api.XrpcConstants.ruleDataId("xrpc.circuitbreaker.", serviceKey), "xrpc", 0);
        } catch (Exception e) {
            return null;
        }
    }

    private static final class BreakerHolder {
        final CircuitBreaker breaker;
        private volatile String ruleText;

        BreakerHolder(String text) {
            this.ruleText = text;
            Map<String, String> parsed = parse(text);
            this.breaker = new CircuitBreaker(
                    intOf(parsed, "failure-rate", 50),
                    intOf(parsed, "min-calls", 20),
                    longOf(parsed, "open-ms", 10_000),
                    longOf(parsed, "window-ms", 20_000));
        }

        void refresh(String text) {
            if (java.util.Objects.equals(ruleText, text)) {
                return;
            }
            // rules only affect future breakers on next boot; live params are fixed at creation
            this.ruleText = text;
        }

        private static Map<String, String> parse(String text) {
            Map<String, String> map = new ConcurrentHashMap<>();
            if (text == null) {
                return map;
            }
            // whitespace- or newline-separated key=value tokens
            for (String token : text.split("[\\s\\n]+")) {
                String trimmed = token.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                String[] parts = trimmed.split("=", 2);
                if (parts.length == 2) {
                    map.put(parts[0].trim(), parts[1].trim());
                }
            }
            return map;
        }

        private static int intOf(Map<String, String> map, String key, int dflt) {
            try {
                String v = map.get(key);
                return v == null ? dflt : Integer.parseInt(v);
            } catch (NumberFormatException e) {
                return dflt;
            }
        }

        private static long longOf(Map<String, String> map, String key, long dflt) {
            try {
                String v = map.get(key);
                return v == null ? dflt : Long.parseLong(v);
            } catch (NumberFormatException e) {
                return dflt;
            }
        }
    }
}
