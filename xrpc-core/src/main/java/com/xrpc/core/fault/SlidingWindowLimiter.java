package com.xrpc.core.fault;

import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Sliding-window rate counter: {@code buckets} slots each covering
 * {@code windowMillis / buckets}, each slot stamped with its absolute start
 * time. Slots from an earlier window are simply stale - their counts only
 * count while their timestamp falls inside the current window. allow() is
 * O(buckets) lock-free.
 */
public final class SlidingWindowLimiter {

    private static final class Slot {
        final long startMillis;
        final AtomicLongArray counter = new AtomicLongArray(1);

        Slot(long startMillis) {
            this.startMillis = startMillis;
        }
    }

    private final int limit;
    private final long bucketMillis;
    private final long windowMillis;
    private final AtomicReferenceArray<Slot> slots;

    public SlidingWindowLimiter(int limitPerWindow, int windowMillis, int bucketCount) {
        this.limit = limitPerWindow;
        this.windowMillis = windowMillis;
        this.bucketMillis = windowMillis / bucketCount;
        this.slots = new AtomicReferenceArray<>(bucketCount);
    }

    /** Register one event and report whether it stays within the limit. */
    public boolean allow() {
        long now = System.currentTimeMillis();
        Slot current = currentSlot(now);
        long windowStart = now - windowMillis;
        long inWindow = 0;
        for (int i = 0; i < slots.length(); i++) {
            Slot slot = slots.get(i);
            if (slot != null && slot.startMillis > windowStart) {
                inWindow += slot.counter.get(0);
            }
        }
        if (inWindow >= limit) {
            return false;
        }
        current.counter.incrementAndGet(0);
        return true;
    }

    private Slot currentSlot(long now) {
        long slotStart = now - now % bucketMillis;
        int index = (int) ((now / bucketMillis) % slots.length());
        while (true) {
            Slot existing = slots.get(index);
            if (existing != null && existing.startMillis == slotStart) {
                return existing;
            }
            Slot fresh = new Slot(slotStart);
            if (existing == null) {
                if (slots.compareAndSet(index, null, fresh)) {
                    return fresh;
                }
            } else if (slots.compareAndSet(index, existing, fresh)) {
                return fresh;
            }
        }
    }
}
