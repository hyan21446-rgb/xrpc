package com.xrpc.api;

/**
 * Framework-wide defaults.
 */
public final class XrpcConstants {

    public static final int DEFAULT_TIMEOUT_MILLIS = 1000;
    public static final int DEFAULT_RETRIES = 2;

    public static final String DEFAULT_VERSION = "1.0.0";
    public static final String DEFAULT_GROUP = "";

    public static final int TIMEOUT_UNSET = -1;
    public static final int RETRIES_UNSET = -1;

    /** Internal attachment keys (framework-private protocol over attachments). */
    public static final String ATTACHMENT_KEY_LOADBALANCE = "xrpc.loadbalance";
    public static final String ATTACHMENT_KEY_FORKS = "xrpc.forks";
    public static final String ATTACHMENT_KEY_TAG = "xrpc.tag";

    /** DynamicConfig group for xrpc-managed keys. */
    public static final String CONFIG_GROUP = "xrpc";

    /** dataId pattern prefix for per-service router rules. */
    public static final String ROUTER_DATA_ID_PREFIX = "xrpc.router.";

    /**
     * Rule dataId for a serviceKey, sanitized for config-center naming rules
     * (nacos allows only {@code [\w.\-]}): {@code :} becomes {@code .},
     * anything else illegal becomes {@code _}. Example:
     * {@code xrpc.ratelimit.com.acme.Foo.1.0.0}.
     */
    public static String ruleDataId(String prefix, String serviceKey) {
        return prefix + serviceKey.replace(':', '.').replaceAll("[^\\w.\\-]", "_");
    }

    private XrpcConstants() {
    }
}
