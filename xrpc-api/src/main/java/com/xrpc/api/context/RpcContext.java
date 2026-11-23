package com.xrpc.api.context;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-local call context. Consumer side: implicit attachments set here are
 * merged into the outgoing request. Provider side: incoming attachments are
 * exposed here before dispatch.
 *
 * <p>Callers MUST clear via {@link #removeContext()} in finally-blocks on the
 * provider side; virtual threads are cheap but ThreadLocal state still leaks
 * if pooled platform threads are used.
 */
public final class RpcContext {

    private static final ThreadLocal<RpcContext> LOCAL = new ThreadLocal<>();

    private final Map<String, String> attachments = new ConcurrentHashMap<>();

    private RpcContext() {
    }

    public static RpcContext getContext() {
        RpcContext ctx = LOCAL.get();
        if (ctx == null) {
            ctx = new RpcContext();
            LOCAL.set(ctx);
        }
        return ctx;
    }

    public static void removeContext() {
        LOCAL.remove();
    }

    public Map<String, String> attachments() {
        return attachments;
    }

    public RpcContext setAttachment(String key, String value) {
        if (value == null) {
            attachments.remove(key);
        } else {
            attachments.put(key, value);
        }
        return this;
    }

    public String getAttachment(String key) {
        return attachments.get(key);
    }

    public void clearAttachments() {
        attachments.clear();
    }
}
