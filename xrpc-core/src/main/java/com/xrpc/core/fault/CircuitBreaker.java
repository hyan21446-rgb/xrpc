package com.xrpc.core.fault;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Service-level circuit breaker, CLOSED / OPEN / HALF_OPEN.
 *
 * <ul>
 *   <li>CLOSED: calls flow; failures within the trailing window are counted.
 *       When calls &gt;= minCalls and failureRate &gt;= threshold, trip to OPEN.</li>
 *   <li>OPEN: calls fail fast for openMillis, then transition to HALF_OPEN.</li>
 *   <li>HALF_OPEN: a single probe call is admitted; success closes the
 *       breaker, failure re-opens it for another cool-down.</li>
 * </ul>
 *
 * Lock-free; per-call overhead is a few CAS operations.
 */
public final class CircuitBreaker {

    public enum State {
        CLOSED, OPEN, HALF_OPEN
    }

    private final int failureRatePercent;
    private final int minCalls;
    private final long openMillis;

    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final AtomicLong openedAt = new AtomicLong();
    private final AtomicLong windowCalls = new AtomicLong();
    private final AtomicLong windowFailures = new AtomicLong();
    private final AtomicLong windowStart = new AtomicLong(System.currentTimeMillis());
    private final AtomicInteger halfOpenInFlight = new AtomicInteger();

    private final long windowMillis;

    public CircuitBreaker(int failureRatePercent, int minCalls, long openMillis, long windowMillis) {
        this.failureRatePercent = failureRatePercent;
        this.minCalls = Math.max(1, minCalls);
        this.openMillis = openMillis;
        this.windowMillis = windowMillis;
    }

    /** Reserve permission to call; false = fail fast (breaker open). */
    public boolean tryAcquire() {
        State current = state.get();
        if (current == State.OPEN) {
            long elapsed = System.currentTimeMillis() - openedAt.get();
            if (elapsed >= openMillis
                    && state.compareAndSet(State.OPEN, State.HALF_OPEN)) {
                halfOpenInFlight.set(1); // exactly one probe
                return true;
            }
            return false;
        }
        if (current == State.HALF_OPEN) {
            return false; // a probe is already in flight
        }
        // CLOSED
        long now = System.currentTimeMillis();
        if (now - windowStart.get() >= windowMillis) {
            // slide: reset the trailing stats window
            windowStart.set(now);
            windowCalls.set(0);
            windowFailures.set(0);
        }
        windowCalls.incrementAndGet();
        return true;
    }

    /** Report the outcome of an admitted call. */
    public void record(boolean success) {
        State current = state.get();
        if (current == State.HALF_OPEN) {
            if (success) {
                state.set(State.CLOSED);
                resetWindow();
            } else {
                trip();
            }
            return;
        }
        if (current == State.CLOSED) {
            if (!success) {
                windowFailures.incrementAndGet();
            }
            long calls = windowCalls.get();
            long failures = windowFailures.get();
            if (calls >= minCalls && failures * 100 >= (long) failureRatePercent * calls) {
                trip();
            }
        }
    }

    private void trip() {
        openedAt.set(System.currentTimeMillis());
        state.set(State.OPEN);
        resetWindow();
    }

    private void resetWindow() {
        windowStart.set(System.currentTimeMillis());
        windowCalls.set(0);
        windowFailures.set(0);
    }

    public State state() {
        return state.get();
    }
}
