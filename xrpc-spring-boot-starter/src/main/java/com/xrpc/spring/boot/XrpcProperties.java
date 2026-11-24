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

    /** Trace propagation (traceId stamping + MDC). */
    private boolean traceEnabled = true;
    /** Built-in admin endpoint port (loopback only; xrpc-admin console polls it). 0 = off. */
    private int adminPort = 0;

    /** Provider rate limiting via dynamic config rules. */
    private boolean rateLimitEnabled = false;

    /** Consumer circuit breaker via dynamic config rules. */
    private boolean circuitBreakerEnabled = false;

    /** Static expected token; empty disables the gate (rotation via dynamic config is recommended). */
    private String authToken = "";

    /** Instance tags for gray release, comma-separated (e.g. gray,canary). Registered as metadata "tags". */
    private String tags = "";

    /** Instance weight for weighted-random LB; 0 = default (100). Registered as metadata "weight". */
    private int weight = 0;

    /** Additional HTTP/JSON protocol port on the same exported services; 0 = disabled. */
    private int httpPort = 0;

    /** Service-mesh mode: consumers talk only to the sidecar (no client-side discovery). */
    private boolean meshEnabled = false;

    /** Sidecar address host:port (default 127.0.0.1:20890). */
    private String meshSidecar = "127.0.0.1:20890";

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

    public boolean isTraceEnabled() {
        return traceEnabled;
    }

    public void setTraceEnabled(boolean traceEnabled) {
        this.traceEnabled = traceEnabled;
    }

    public int getAdminPort() {
        return adminPort;
    }

    public void setAdminPort(int adminPort) {
        this.adminPort = adminPort;
    }

    public boolean isRateLimitEnabled() {
        return rateLimitEnabled;
    }

    public void setRateLimitEnabled(boolean rateLimitEnabled) {
        this.rateLimitEnabled = rateLimitEnabled;
    }

    public boolean isCircuitBreakerEnabled() {
        return circuitBreakerEnabled;
    }

    public void setCircuitBreakerEnabled(boolean circuitBreakerEnabled) {
        this.circuitBreakerEnabled = circuitBreakerEnabled;
    }

    public String getAuthToken() {
        return authToken;
    }

    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String tags) {
        this.tags = tags;
    }

    public int getWeight() {
        return weight;
    }

    public void setWeight(int weight) {
        this.weight = weight;
    }

    public int getHttpPort() {
        return httpPort;
    }

    public void setHttpPort(int httpPort) {
        this.httpPort = httpPort;
    }

    public boolean isMeshEnabled() {
        return meshEnabled;
    }

    public void setMeshEnabled(boolean meshEnabled) {
        this.meshEnabled = meshEnabled;
    }

    public String getMeshSidecar() {
        return meshSidecar;
    }

    public void setMeshSidecar(String meshSidecar) {
        this.meshSidecar = meshSidecar;
    }
}
