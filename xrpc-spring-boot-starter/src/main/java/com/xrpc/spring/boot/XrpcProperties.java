package com.xrpc.spring.boot;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code xrpc.*} application-level configuration.
 */
@ConfigurationProperties(prefix = "xrpc")
public class XrpcProperties {

    /** Registry type: memory (local mode) or nacos. */
    private String registryType = "memory";

    /** Nacos server address, e.g. 127.0.0.1:8848. */
    private String registryAddress = "127.0.0.1:8848";

    private String application = "default";

    private int port = 20880;

    private long timeoutMillis = 1000;

    private int retries = 2;

    public String getRegistryType() {
        return registryType;
    }

    public void setRegistryType(String registryType) {
        this.registryType = registryType;
    }

    public String getRegistryAddress() {
        return registryAddress;
    }

    public void setRegistryAddress(String registryAddress) {
        this.registryAddress = registryAddress;
    }

    public String getApplication() {
        return application;
    }

    public void setApplication(String application) {
        this.application = application;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public long getTimeoutMillis() {
        return timeoutMillis;
    }

    public void setTimeoutMillis(long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    public int getRetries() {
        return retries;
    }

    public void setRetries(int retries) {
        this.retries = retries;
    }
}
