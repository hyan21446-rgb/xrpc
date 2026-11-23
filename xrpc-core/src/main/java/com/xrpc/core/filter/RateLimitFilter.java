package com.xrpc.core.filter;

import com.xrpc.api.extension.DynamicConfig;
import com.xrpc.api.extension.Filter;
import com.xrpc.api.extension.FilterChain;
import com.xrpc.api.extension.FilterScope;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.common.protocol.ResponseCode;
import com.xrpc.core.fault.RejectionException;
import com.xrpc.core.fault.SlidingWindowLimiter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Provider-side per-service rate limiting, hot-updatable from dynamic config.
 *
 * <pre>
 * dataId = xrpc.ratelimit.{serviceKey}, group = xrpc
 * content: default=100            # QPS budget for the whole service
 *          who=5                  # per-method override (methodName=QPS)
 * </pre>
 *
 * When the rule text changes the limiters rebuild on the next call; buckets
 * reset (fresh window) which is acceptable for a governance knob.
 */
public final class RateLimitFilter implements Filter {

    private final DynamicConfig config;

    private final ConcurrentHashMap<String, Rules> rules = new ConcurrentHashMap<>();

    public RateLimitFilter(DynamicConfig config) {
        this.config = config;
    }

    @Override
    public FilterScope scope() {
        return FilterScope.PROVIDER;
    }

    @Override
    public int order() {
        return 0;
    }

    @Override
    public Object invoke(FilterChain chain, Invocation invocation) throws Throwable {
        Rules rule = rules.computeIfAbsent(invocation.serviceKey(), this::load);
        rule.refresh(currentRuleText(invocation.serviceKey()));
        if (!rule.allow(invocation.methodName())) {
            throw new RejectionException(ResponseCode.RATE_LIMITED,
                    "rate limited: " + invocation.serviceKey() + "." + invocation.methodName()
                            + " limit=" + rule.methodLimit(invocation.methodName()) + "/s");
        }
        return chain.next(invocation);
    }

    private Rules load(String serviceKey) {
        return new Rules(currentRuleText(serviceKey));
    }

    /** Snapshot read only - both in-memory and Nacos impls serve from a local map. */
    private String currentRuleText(String serviceKey) {
        if (config == null) {
            return null;
        }
        try {
            return config.get(dataId(serviceKey), "xrpc", 0);
        } catch (Exception e) {
            return null;
        }
    }

    static String dataId(String serviceKey) {
        return com.xrpc.api.XrpcConstants.ruleDataId("xrpc.ratelimit.", serviceKey);
    }

    static final class Rules {
        private volatile String lastText;
        private volatile Integer defaultQps;
        private volatile Map<String, Integer> methodQps;
        private final ConcurrentHashMap<String, SlidingWindowLimiter> limiters = new ConcurrentHashMap<>();

        Rules(String text) {
            parse(text);
        }

        /** Rebuild limits when the rule text changed (hot update). */
        synchronized void refresh(String text) {
            if (java.util.Objects.equals(lastText, text)) {
                return;
            }
            parse(text);
            limiters.clear();
        }

        private void parse(String text) {
            this.lastText = text;
            Integer def = null;
            Map<String, Integer> per = new ConcurrentHashMap<>();
            if (text != null && !text.isBlank()) {
                // whitespace- or newline-separated key=value tokens
                for (String token : text.split("[\\s\\n]+")) {
                    String trimmed = token.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                        continue;
                    }
                    String[] parts = trimmed.split("=", 2);
                    if (parts.length != 2) {
                        continue;
                    }
                    try {
                        int qps = Integer.parseInt(parts[1].trim());
                        if ("default".equals(parts[0].trim())) {
                            def = qps;
                        } else {
                            per.put(parts[0].trim(), qps);
                        }
                    } catch (NumberFormatException ignored) {
                        // skip malformed token
                    }
                }
            }
            this.defaultQps = def;
            this.methodQps = per;
        }

        boolean allow(String methodName) {
            Integer qps = methodLimit(methodName);
            if (qps == null) {
                return true;
            }
            return limiters.computeIfAbsent(methodName, k ->
                    new SlidingWindowLimiter(qps, 1000, 10)).allow();
        }

        Integer methodLimit(String methodName) {
            Integer per = methodQps.get(methodName);
            return per != null ? per : defaultQps;
        }
    }
}
