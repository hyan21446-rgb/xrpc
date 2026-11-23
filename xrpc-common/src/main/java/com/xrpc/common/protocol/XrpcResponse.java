package com.xrpc.common.protocol;

import java.io.Serializable;

/**
 * RESPONSE body model. {@code data} carries the return value, or a String
 * message describing the failure when {@code code != OK}.
 */
public class XrpcResponse implements Serializable {

    private static final long serialVersionUID = 1L;

    private int code;
    private String message;
    private Object data;

    public static XrpcResponse ok(Object data) {
        XrpcResponse resp = new XrpcResponse();
        resp.code = ResponseCode.OK.value();
        resp.data = data;
        return resp;
    }

    public static XrpcResponse error(ResponseCode code, String message) {
        XrpcResponse resp = new XrpcResponse();
        resp.code = code.value();
        resp.message = message;
        return resp;
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public Object getData() {
        return data;
    }

    public void setData(Object data) {
        this.data = data;
    }

    public boolean isOk() {
        return code == ResponseCode.OK.value();
    }

    @Override
    public String toString() {
        return "XrpcResponse{code=" + code + ", message=" + message + '}';
    }
}
