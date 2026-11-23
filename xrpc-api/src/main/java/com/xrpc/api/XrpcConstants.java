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

    private XrpcConstants() {
    }
}
