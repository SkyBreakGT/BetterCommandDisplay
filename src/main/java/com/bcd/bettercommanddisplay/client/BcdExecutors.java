package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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

    private static final ExecutorService LEXICON = Executors.newSingleThreadExecutor(LOW);
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(LOW);
    private static final ExecutorService COMPUTE = Executors.newFixedThreadPool(2, NORM);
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
