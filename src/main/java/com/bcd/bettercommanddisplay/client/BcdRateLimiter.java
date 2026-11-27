package com.bcd.bettercommanddisplay.client;

import java.util.concurrent.atomic.AtomicLong;

// 令牌桶限流：限制第三方模组通过开放 API 高频读取词库。
// 不依赖任何调度线程，纯原子计数 + 时间差补充令牌，开销极低。
// 用法：tryAcquire() 成功才放行，失败直接返回空结果/缓存，不抛异常。
public final class BcdRateLimiter {
    private final double perSecond;
    private final double burst;
    private final AtomicLong tokensMicros; // 当前令牌数 * 1_000_000，避免浮点
    private volatile long lastRefillMicros;

    public BcdRateLimiter(double perSecond, double burst) {
        this.perSecond = Math.max(0, perSecond);
        this.burst = Math.max(1, burst);
        this.tokensMicros = new AtomicLong((long) (burst * 1_000_000));
        this.lastRefillMicros = System.nanoTime() / 1_000;
    }

    public boolean tryAcquire() {
        if (perSecond <= 0) {
            return true; // 0 表示不限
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
        // 只让一个线程做补充，其它线程跳过；补充量按时间差线性计算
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
