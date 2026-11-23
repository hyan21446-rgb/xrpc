package com.xrpc.api.exception;

/**
 * Connection refused / reset / broken before a verdict arrived. The call is
 * KNOWN NOT to have executed, so failover retry is safe by default.
 */
public class XrpcNetworkException extends XrpcException {

    public XrpcNetworkException(String message) {
        super(message);
    }

    public XrpcNetworkException(String message, Throwable cause) {
        super(message, cause);
    }
}
