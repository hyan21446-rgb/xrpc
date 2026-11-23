package com.xrpc.remoting.client;

import com.xrpc.api.exception.XrpcNetworkException;
import com.xrpc.api.exception.XrpcTimeoutException;
import com.xrpc.common.protocol.MessageFrame;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Per-connection request bookkeeping: requestId -> pending future. A response
 * (or channel death, or timeout budget) resolves exactly one entry; entries are
 * removed upon resolution, bounding memory by in-flight calls.
 */
final class ChannelSession {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ChannelSession.class);

    private final ConcurrentHashMap<Long, CompletableFuture<MessageFrame>> pending = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ScheduledFuture<?>> timeouts = new ConcurrentHashMap<>();

    CompletableFuture<MessageFrame> await(long requestId, long timeoutMillis, ScheduledExecutorService scheduler) {
        CompletableFuture<MessageFrame> future = new CompletableFuture<>();
        CompletableFuture<MessageFrame> existing = pending.putIfAbsent(requestId, future);
        if (existing != null) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("duplicate requestId " + requestId));
        }
        ScheduledFuture<?> task = scheduler.schedule(() -> timeout(requestId, timeoutMillis),
                timeoutMillis, TimeUnit.MILLISECONDS);
        timeouts.put(requestId, task);
        return future;
    }

    void complete(long requestId, MessageFrame frame) {
        CompletableFuture<MessageFrame> future = pending.remove(requestId);
        ScheduledFuture<?> task = timeouts.remove(requestId);
        if (task != null) {
            task.cancel(false);
        }
        if (future != null) {
            future.complete(frame);
        }
    }

    /** Fail exactly one pending request (e.g. write failed before leaving the client). */
    void failRequest(long requestId, Throwable cause) {
        CompletableFuture<MessageFrame> future = pending.remove(requestId);
        ScheduledFuture<?> task = timeouts.remove(requestId);
        if (task != null) {
            task.cancel(false);
        }
        if (future != null) {
            future.completeExceptionally(cause);
        }
    }

    private void timeout(long requestId, long timeoutMillis) {
        CompletableFuture<MessageFrame> future = pending.remove(requestId);
        timeouts.remove(requestId);
        if (future != null) {
            // Timeout means UNCERTAIN outcome; the request may have been executed.
            future.completeExceptionally(
                    new XrpcTimeoutException("request " + requestId + " timed out after " + timeoutMillis + "ms"));
        }
    }

    /** Channel died: pending calls on it are known-not-executed only if unsent; treat as network failure. */
    void failAll(Throwable cause) {
        for (var entry : pending.entrySet()) {
            ScheduledFuture<?> task = timeouts.remove(entry.getKey());
            if (task != null) {
                task.cancel(false);
            }
            entry.getValue().completeExceptionally(new XrpcNetworkException(
                    "connection closed with pending requests", cause));
        }
        pending.clear();
        if (log.isDebugEnabled()) {
            log.debug("session failed, in-flight drained");
        }
    }
}
