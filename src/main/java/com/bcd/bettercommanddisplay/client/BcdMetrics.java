package com.bcd.bettercommanddisplay.client;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

// 轻量性能指标采集：词库加载耗时、搜索耗时、GC、内存、线程池。
// 全部用原子计数，无锁，采集开销纳秒级，不影响游戏帧。
public final class BcdMetrics {
    private BcdMetrics() {
    }

    // 词库加载
    private static final AtomicLong lexiconLoadCount = new AtomicLong();
    private static final AtomicLong lexiconLoadTotalMs = new AtomicLong();
    private static final AtomicLong lexiconLoadLastMs = new AtomicLong();
    private static volatile int lexiconEntryCount = 0;

    // 搜索耗时（毫秒 * 1_000_000 存纳秒，再换算）
    private static final AtomicLong searchCount = new AtomicLong();
    private static final AtomicLong searchTotalNs = new AtomicLong();
    private static final AtomicLong searchMaxNs = new AtomicLong();
    // 简单滑动窗口：最近 100 次搜索耗时，算 p95
    private static final long[] searchWindow = new long[100];
    private static final AtomicLong searchWindowIdx = new AtomicLong();
    private static final Object WINDOW_LOCK = new Object();

    // 自定义建议列表（# 指令）命中
    private static final AtomicLong hashSuggestHits = new AtomicLong();

    public static void recordLexiconLoad(long ms, int entries) {
        lexiconLoadCount.incrementAndGet();
        lexiconLoadTotalMs.addAndGet(ms);
        lexiconLoadLastMs.set(ms);
        lexiconEntryCount = entries;
    }

    public static void recordSearch(long ns) {
        searchCount.incrementAndGet();
        searchTotalNs.addAndGet(ns);
        searchMaxNs.accumulateAndGet(ns, Math::max);
        int idx = (int) (searchWindowIdx.getAndIncrement() % searchWindow.length);
        synchronized (WINDOW_LOCK) {
            searchWindow[idx] = ns;
        }
    }

    public static void recordHashSuggestHit() {
        hashSuggestHits.incrementAndGet();
    }

    public static class Snapshot {
        public long lexiconLoadCount;
        public long lexiconLoadAvgMs;
        public long lexiconLoadLastMs;
        public int lexiconEntries;
        public long searchCount;
        public long searchAvgUs;
        public long searchMaxUs;
        public long searchP95Us;
        public long hashSuggestHits;
        public long gcCount;
        public long gcTimeMs;
        public long usedMemMb;
        public long maxMemMb;
        public int activeThreads;
    }

    public static Snapshot snapshot() {
        Snapshot s = new Snapshot();
        s.lexiconLoadCount = lexiconLoadCount.get();
        s.lexiconLoadAvgMs = s.lexiconLoadCount == 0 ? 0 : lexiconLoadTotalMs.get() / s.lexiconLoadCount;
        s.lexiconLoadLastMs = lexiconLoadLastMs.get();
        s.lexiconEntries = lexiconEntryCount;
        s.searchCount = searchCount.get();
        s.searchAvgUs = s.searchCount == 0 ? 0 : searchTotalNs.get() / s.searchCount / 1000;
        s.searchMaxUs = searchMaxNs.get() / 1000;
        s.searchP95Us = p95SearchUs();
        s.hashSuggestHits = hashSuggestHits.get();

        // GC
        long gcCount = 0, gcTime = 0;
        for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += b.getCollectionCount();
            gcTime += b.getCollectionTime();
        }
        s.gcCount = gcCount;
        s.gcTimeMs = gcTime;

        // 内存
        Runtime rt = Runtime.getRuntime();
        s.usedMemMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        s.maxMemMb = rt.maxMemory() / (1024 * 1024);

        // 线程：只数 BCD 前缀的线程。用 ThreadGroup.enumerate 比 getAllStackTraces 便宜
        // （后者会抓所有线程的栈，诊断页每帧调一次会卡）
        ThreadGroup root = Thread.currentThread().getThreadGroup();
        while (root.getParent() != null) {
            root = root.getParent();
        }
        Thread[] threads = new Thread[root.activeCount() + 8];
        int n = root.enumerate(threads);
        int count = 0;
        for (int i = 0; i < n; i++) {
            Thread t = threads[i];
            if (t != null && t.getName() != null && t.getName().startsWith("BCD")) {
                count++;
            }
        }
        s.activeThreads = count;
        return s;
    }

    private static long p95SearchUs() {
        long[] copy;
        synchronized (WINDOW_LOCK) {
            copy = searchWindow.clone();
        }
        List<Long> vals = new ArrayList<>();
        for (long v : copy) {
            if (v > 0) {
                vals.add(v);
            }
        }
        if (vals.isEmpty()) {
            return 0;
        }
        vals.sort(Long::compare);
        int idx = (int) (vals.size() * 0.95);
        if (idx >= vals.size()) {
            idx = vals.size() - 1;
        }
        return vals.get(idx) / 1000;
    }

    public static void reset() {
        lexiconLoadCount.set(0);
        lexiconLoadTotalMs.set(0);
        lexiconLoadLastMs.set(0);
        searchCount.set(0);
        searchTotalNs.set(0);
        searchMaxNs.set(0);
        hashSuggestHits.set(0);
        synchronized (WINDOW_LOCK) {
            for (int i = 0; i < searchWindow.length; i++) {
                searchWindow[i] = 0;
            }
        }
    }
}
