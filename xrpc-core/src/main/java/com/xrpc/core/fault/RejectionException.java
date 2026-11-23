package com.xrpc.core.fault;

import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.common.protocol.ResponseCode;

/**
 * Provider-side governance rejection (auth / rate limit): carries the wire
 * code so the response encoder does not guess from messages. Never retried
 * by consumers - rejections are deliberate, not transient.
 */
public final class RejectionException extends XrpcFrameworkException {

    private final ResponseCode code;

    public RejectionException(ResponseCode code, String message) {
        super(message);
        this.code = code;
    }

    public ResponseCode responseCode() {
        return code;
    }
}
