package com.xrpc.core.config;

/**
 * Per-reference consumer configuration (mirrors {@code @XrpcReference} fields);
 * unset values fall through to {@link XrpcSettings}.
 */
public final class ReferenceConfig {

    private String group = "";
    private String version = "";
    private long timeoutMillis = -1;
    private int retries = -1;
    private String loadBalance = "";
    private String cluster = "";
    private String url = "";
    /** Real service interface name for generic references (GenericService proxy). */
    private String serviceName = "";

    public static ReferenceConfig create() {
        return new ReferenceConfig();
    }

    public String group() {
        return group;
    }

    public ReferenceConfig group(String group) {
        this.group = group == null ? "" : group;
        return this;
    }

    public String version() {
        return version;
    }

    public ReferenceConfig version(String version) {
        this.version = version == null ? "" : version;
        return this;
    }

    public long timeoutMillis() {
        return timeoutMillis;
    }

    public ReferenceConfig timeoutMillis(long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
        return this;
    }

    public int retries() {
        return retries;
    }

    public ReferenceConfig retries(int retries) {
        this.retries = retries;
        return this;
    }

    public String loadBalance() {
        return loadBalance;
    }

    public ReferenceConfig loadBalance(String loadBalance) {
        this.loadBalance = loadBalance == null ? "" : loadBalance;
        return this;
    }

    public String cluster() {
        return cluster;
    }

    public ReferenceConfig cluster(String cluster) {
        this.cluster = cluster == null ? "" : cluster;
        return this;
    }

    /** Point-to-point address {@code host:port}; empty = registry discovery. */
    public String url() {
        return url;
    }

    public ReferenceConfig url(String url) {
        this.url = url == null ? "" : url;
        return this;
    }

    /** Real service interface name (generic calls only; empty = proxy interface). */
    public String serviceName() {
        return serviceName;
    }

    public ReferenceConfig serviceName(String serviceName) {
        this.serviceName = serviceName == null ? "" : serviceName;
        return this;
    }
}
