package com.xrpc.api.exception;

/**
 * Framework-level failure: serialization error, unknown service, malformed
 * request, unsupported protocol version. Never retried.
 */
public class XrpcFrameworkException extends XrpcException {

    public XrpcFrameworkException(String message) {
        super(message);
    }

    public XrpcFrameworkException(String message, Throwable cause) {
        super(message, cause);
    }
}
