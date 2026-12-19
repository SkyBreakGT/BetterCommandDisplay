package com.bcd.bettercommanddisplay.client;

import java.util.concurrent.atomic.AtomicLong;

public final class BcdRateLimiter {
    private final double perSecond;
    private final double burst;
    private final AtomicLong tokensMicros;
    private volatile long lastRefillMicros;

    public BcdRateLimiter(double perSecond, double burst) {
        this.perSecond = Math.max(0, perSecond);
        this.burst = Math.max(1, burst);
        this.tokensMicros = new AtomicLong((long) (burst * 1_000_000));
        this.lastRefillMicros = System.nanoTime() / 1_000;
    }

    public boolean tryAcquire() {
        if (perSecond <= 0) {
            return true;
        }
        refill();
        while (true) {
            long cur = tokensMicros.get();
            if (cur < 1_000_000) {
                return false;
            }
            if (tokensMicros.compareAndSet(cur, cur - 1_000_000)) {
                return true;
            }
        }
    }

    private void refill() {
        long now = System.nanoTime() / 1_000;
        long last = lastRefillMicros;
        if (now <= last) {
            return;
        }
        if (lastRefillMicros == last) {
            synchronized (this) {
                long now2 = System.nanoTime() / 1_000;
                long last2 = lastRefillMicros;
                if (now2 > last2) {
                    double elapsedSec = (now2 - last2) / 1_000_000.0;
                    long addMicros = (long) (elapsedSec * perSecond * 1_000_000);
                    if (addMicros > 0) {
                        long cap = (long) (burst * 1_000_000);
                        tokensMicros.updateAndGet(v -> Math.min(cap, v + addMicros));
                        lastRefillMicros = now2;
                    }
                }
            }
        }
    }
}
