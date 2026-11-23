package com.xrpc.core.fault;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CircuitBreakerTest {

    @Test
    void tripsOnFailureRateAndRecoversAfterCoolDown() throws InterruptedException {
        CircuitBreaker breaker = new CircuitBreaker(50, 4, 80, 10_000);
        assertEquals(CircuitBreaker.State.CLOSED, breaker.state());

        // 4 calls, 2 failures -> 50% >= threshold, min calls met -> OPEN
        for (int i = 0; i < 2; i++) {
            assertTrue(breaker.tryAcquire());
            breaker.record(true);
            assertTrue(breaker.tryAcquire());
            breaker.record(false);
        }
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());
        assertFalse(breaker.tryAcquire(), "open breaker must fail fast");
        assertFalse(breaker.tryAcquire());

        // cool down -> HALF_OPEN admits exactly one probe
        Thread.sleep(100);
        assertTrue(breaker.tryAcquire(), "half-open admits the probe");
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.state());

        // probe succeeds -> CLOSED again
        breaker.record(true);
        assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
    }

    @Test
    void failedProbeReopens() throws InterruptedException {
        CircuitBreaker breaker = new CircuitBreaker(100, 1, 50, 10_000);
        assertTrue(breaker.tryAcquire());
        breaker.record(false);
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());

        Thread.sleep(70);
        assertTrue(breaker.tryAcquire(), "probe admitted");
        assertFalse(breaker.tryAcquire(), "only one probe at a time");
        breaker.record(false);
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());
        assertFalse(breaker.tryAcquire());
    }

    @Test
    void belowMinCallsNeverTrips() {
        CircuitBreaker breaker = new CircuitBreaker(10, 10, 1000, 10_000);
        for (int i = 0; i < 9; i++) {
            assertTrue(breaker.tryAcquire());
            breaker.record(false); // 100% failure but only 9 calls
        }
        assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
    }
}
