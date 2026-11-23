package com.xrpc.common.protocol;

/**
 * Response verdict codes. The mapping to exception types is the retry-semantics
 * contract of the framework (see spec section 8):
 *
 * <ul>
 *   <li>{@code OK} - normal return</li>
 *   <li>{@code BIZ_ERROR} - provider business exception, never retried</li>
 *   <li>{@code TIMEOUT} - uncertain outcome, retried only for idempotent methods</li>
 *   <li>{@code NETWORK} - known-not-executed, safe to failover</li>
 *   <li>{@code SERIALIZE_ERROR}, {@code SERVICE_NOT_FOUND}, {@code BAD_REQUEST},
 *       {@code UNSUPPORTED_VERSION} - framework errors, never retried</li>
 * </ul>
 */
public enum ResponseCode {

    OK(0),
    BIZ_ERROR(1),
    TIMEOUT(2),
    NETWORK(3),
    SERIALIZE_ERROR(4),
    SERVICE_NOT_FOUND(5),
    BAD_REQUEST(6),
    UNSUPPORTED_VERSION(7),
    /** Provider rejected the call before business execution (auth). */
    UNAUTHORIZED(8),
    /** Provider rate limit exceeded (back off). */
    RATE_LIMITED(9);

    private final int value;

    ResponseCode(int value) {
        this.value = value;
    }

    public int value() {
        return value;
    }

    public static ResponseCode of(int value) {
        for (ResponseCode code : values()) {
            if (code.value == value) {
                return code;
            }
        }
        return null;
    }
}
