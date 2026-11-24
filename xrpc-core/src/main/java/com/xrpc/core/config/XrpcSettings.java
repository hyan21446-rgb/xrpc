package com.xrpc.core.config;

import com.xrpc.api.XrpcConstants;

/**
 * Application-level settings; every value is the last resort of the
 * method-level > interface-level > application-level precedence chain.
 */
public final class XrpcSettings {

    private final String application;
    private final int serverPort;
    private final long defaultTimeoutMillis;
    private final int defaultRetries;
    private final String defaultCluster;
    private final String defaultLoadBalance;
    private final String serialization;
    private final boolean traceEnabled;
    private final int adminPort;
    private final String tags;
    private final int weight;
    private final int httpPort;
    private final boolean meshEnabled;
    private final String meshSidecar;

    private XrpcSettings(Builder b) {
        this.application = b.application;
        this.serverPort = b.serverPort;
        this.defaultTimeoutMillis = b.defaultTimeoutMillis;
        this.defaultRetries = b.defaultRetries;
        this.defaultCluster = b.defaultCluster;
        this.defaultLoadBalance = b.defaultLoadBalance;
        this.serialization = b.serialization;
        this.traceEnabled = b.traceEnabled;
        this.adminPort = b.adminPort;
        this.tags = b.tags;
        this.weight = b.weight;
        this.httpPort = b.httpPort;
        this.meshEnabled = b.meshEnabled;
        this.meshSidecar = b.meshSidecar;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String application() {
        return application;
    }

    public int serverPort() {
        return serverPort;
    }

    public long defaultTimeoutMillis() {
        return defaultTimeoutMillis;
    }

    public int defaultRetries() {
        return defaultRetries;
    }

    public String defaultCluster() {
        return defaultCluster;
    }

    public String defaultLoadBalance() {
        return defaultLoadBalance;
    }

    public String serialization() {
        return serialization;
    }

    public boolean traceEnabled() {
        return traceEnabled;
    }

    /** Built-in admin endpoint port (loopback only); 0 = disabled. */
    public int adminPort() {
        return adminPort;
    }

    /** Instance tags for gray release, comma-separated (e.g. "gray,canary"); empty = none. */
    public String tags() {
        return tags;
    }

    /** Instance weight for weighted-random LB; 0 = default (100). */
    public int weight() {
        return weight;
    }

    /** Additional HTTP/JSON protocol port; 0 = disabled. */
    public int httpPort() {
        return httpPort;
    }

    /** Service-mesh mode: all calls go to the local sidecar. */
    public boolean meshEnabled() {
        return meshEnabled;
    }

    /** Sidecar address {@code host:port}; used when mesh mode is enabled. */
    public String meshSidecar() {
        return meshSidecar;
    }

    public static final class Builder {

        private String application = "default";
        private int serverPort = 20880;
        private long defaultTimeoutMillis = XrpcConstants.DEFAULT_TIMEOUT_MILLIS;
        private int defaultRetries = XrpcConstants.DEFAULT_RETRIES;
        private String defaultCluster = "failover";
        private String defaultLoadBalance = "";
        private String serialization = "hessian";
        private boolean traceEnabled = true;
        private int adminPort = 0;
        private String tags = "";
        private int weight = 0;
        private int httpPort = 0;
        private boolean meshEnabled = false;
        private String meshSidecar = "127.0.0.1:20890";

        public Builder application(String application) {
            this.application = application;
            return this;
        }

        public Builder serverPort(int serverPort) {
            this.serverPort = serverPort;
            return this;
        }

        public Builder defaultTimeoutMillis(long defaultTimeoutMillis) {
            this.defaultTimeoutMillis = defaultTimeoutMillis;
            return this;
        }

        public Builder defaultRetries(int defaultRetries) {
            this.defaultRetries = defaultRetries;
            return this;
        }

        public Builder defaultCluster(String defaultCluster) {
            this.defaultCluster = defaultCluster;
            return this;
        }

        public Builder defaultLoadBalance(String defaultLoadBalance) {
            this.defaultLoadBalance = defaultLoadBalance;
            return this;
        }

        public Builder serialization(String serialization) {
            this.serialization = serialization;
            return this;
        }

        public Builder traceEnabled(boolean traceEnabled) {
            this.traceEnabled = traceEnabled;
            return this;
        }

        public Builder adminPort(int adminPort) {
            this.adminPort = adminPort;
            return this;
        }

        public Builder tags(String tags) {
            this.tags = tags;
            return this;
        }

        public Builder weight(int weight) {
            this.weight = weight;
            return this;
        }

        /** Additional HTTP/JSON protocol port; 0 = disabled. */
        public Builder httpPort(int httpPort) {
            this.httpPort = httpPort;
            return this;
        }

        /** Route all calls through a sidecar (client-side discovery/LB disabled). */
        public Builder meshEnabled(boolean meshEnabled) {
            this.meshEnabled = meshEnabled;
            return this;
        }

        public Builder meshSidecar(String meshSidecar) {
            this.meshSidecar = meshSidecar;
            return this;
        }

        public XrpcSettings build() {
            return new XrpcSettings(this);
        }
    }
}
