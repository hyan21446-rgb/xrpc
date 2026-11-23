package com.xrpc.api.exception;

/**
 * Call exceeded its timeout budget. The outcome is UNCERTAIN: the request may
 * already have been executed on the provider. Automatic retry requires the
 * method to be annotated {@code @XrpcIdempotent}.
 */
public class XrpcTimeoutException extends XrpcException {

    public XrpcTimeoutException(String message) {
        super(message);
    }
}
