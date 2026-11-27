package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// 统一线程池：所有后台任务（词库加载、权重写盘、索引构建、图片解码、导出）
// 都走这里，避免到处 new Thread 造成线程数失控。
// 词库加载与写盘各自独占单线程：串行执行、不需要加锁，也不会互相抢 IO。
public final class BcdExecutors {
    private BcdExecutors() {
    }

    private static final ThreadFactory LOW = r -> {
        Thread t = new Thread(r, "BCD-Worker-Low");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    };

    private static final AtomicInteger NORM_SEQ = new AtomicInteger();
    private static final ThreadFactory NORM = r -> {
        Thread t = new Thread(r, "BCD-Worker-" + NORM_SEQ.incrementAndGet());
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    };

    // 词库加载 / 重载：单线程串行，reload 本身 synchronized 但多线程抢锁没必要
    private static final ExecutorService LEXICON = Executors.newSingleThreadExecutor(LOW);
    // 写盘类任务（权重、宏、导出、背景图解码）：单线程串行，避免并发写同一文件
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(LOW);
    // 通用计算（搜索索引构建、第三方 API 限流之外的杂活）：固定 2 线程
    private static final ExecutorService COMPUTE = Executors.newFixedThreadPool(2, NORM);
    // 定时任务（权重延迟写盘等）：复用 BcdSearchWeights 已有的，这里留一个通用调度器
    private static final ScheduledExecutorService SCHEDULED = Executors.newSingleThreadScheduledExecutor(LOW);

    public static ExecutorService lexicon() {
        return LEXICON;
    }

    public static ExecutorService io() {
        return IO;
    }

    public static ExecutorService compute() {
        return COMPUTE;
    }

    public static ScheduledExecutorService scheduled() {
        return SCHEDULED;
    }

    // 统一的异常兜底：后台线程抛异常不能把整个池子拖死，记日志后继续
    public static void runLexicon(Runnable r) {
        LEXICON.execute(wrap(r, "词库"));
    }

    public static void runIo(Runnable r) {
        IO.execute(wrap(r, "IO"));
    }

    public static void runCompute(Runnable r) {
        COMPUTE.execute(wrap(r, "计算"));
    }

    private static Runnable wrap(Runnable r, String tag) {
        return () -> {
            try {
                r.run();
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] {} 后台任务异常：{}", tag, t.toString());
            }
        };
    }

    // 游戏退出时 Forge 会关所有非守护线程，这里显式关一遍并等一小会，
    // 避免词库/权重写到一半被强制中断导致文件损坏
    public static void shutdown() {
        for (ExecutorService es : new ExecutorService[]{LEXICON, IO, COMPUTE, SCHEDULED}) {
            es.shutdown();
        }
        try {
            if (!LEXICON.awaitTermination(2, TimeUnit.SECONDS)) {
                LEXICON.shutdownNow();
            }
            if (!IO.awaitTermination(2, TimeUnit.SECONDS)) {
                IO.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
