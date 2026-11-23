package com.xrpc.api.exception;

/**
 * Business exception thrown by the provider implementation. Never retried;
 * propagated to the consumer as-is.
 */
public class XrpcBizException extends XrpcException {

    public XrpcBizException(String message) {
        super(message);
    }

    public XrpcBizException(String message, Throwable cause) {
        super(message, cause);
    }
}
