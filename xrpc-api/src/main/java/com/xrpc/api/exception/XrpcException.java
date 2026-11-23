package com.xrpc.api.exception;

/**
 * Base of all xrpc exceptions. The concrete subtype is the retry-decision input:
 * see {@link XrpcNetworkException} and {@link XrpcTimeoutException} for the
 * critical distinction.
 */
public class XrpcException extends RuntimeException {

    public XrpcException(String message) {
        super(message);
    }

    public XrpcException(String message, Throwable cause) {
        super(message, cause);
    }
}
