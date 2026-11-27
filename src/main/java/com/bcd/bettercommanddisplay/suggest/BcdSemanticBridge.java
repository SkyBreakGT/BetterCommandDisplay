package com.bcd.bettercommanddisplay.suggest;

import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.api.BcdSemanticProvider;
import com.bcd.bettercommanddisplay.client.BcdExecutors;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

// 可选语义扩展的桥接：只在本地检索完全没有结果时调用扩展包。
// 主分支不带任何模型依赖，没装扩展时这里第一行就返回，零开销。
//
// 性能红线（架构设计 v4.0 第六部分）：
//   1. 300ms 防抖：输入停顿 300ms 后才触发后台推理，逐键输入不触发模型
//   2. 500ms 超时：推理超过 500ms 直接抛弃结果，退回本地搜索
//   3. 100MB 内存熔断：JVM 可用内存不足 100MB 时跳过推理，防止 OOM
//   4. 推理在 BCD 计算线程池执行，绝不阻塞渲染帧
final class BcdSemanticBridge {
    private BcdSemanticBridge() {
    }

    // 防抖间隔：打字停顿超过这个时长才触发推理
    private static final long DEBOUNCE_MS = 300;
    // 推理超时：超过这个时长抛弃结果
    private static final long TIMEOUT_MS = 500;
    // 内存熔断阈值：JVM 可用内存低于这个值时禁用 LLM
    private static final long MEM_FUSE_MB = 100;

    // 当前正在等防抖的 query（volatile：渲染线程写，调度线程读）
    private static volatile String pendingQuery = null;
    // 已完成推理的结果缓存：query → keys 列表
    private static final AtomicReference<CachedResult> RESULT_CACHE = new AtomicReference<>(null);
    // 防抖任务句柄：新 query 到来时取消旧的
    private static volatile java.util.concurrent.ScheduledFuture<?> debounceTask = null;

    private record CachedResult(String query, List<String> keys) {
    }

    static List<LexiconEntry> augment(List<LexiconEntry> pool, String query, List<LexiconEntry> local, int limit) {
        if (!local.isEmpty() || query.length() < 2 || local.size() >= limit) {
            return local;
        }
        BcdSemanticProvider provider;
        try {
            provider = BcdApi.semanticProvider();
        } catch (Throwable ignored) {
            return local;
        }
        if (provider == null || !provider.available()) {
            return local;
        }

        // 内存熔断：可用内存不足 100MB 时跳过推理
        if (availableMemoryMb() < MEM_FUSE_MB) {
            return local;
        }

        // 命中缓存且 query 一致：直接用缓存结果
        CachedResult cached = RESULT_CACHE.get();
        if (cached != null && query.equals(cached.query)) {
            return merge(pool, local, cached.keys, limit);
        }

        // 没命中缓存：触发防抖推理（不阻塞当前帧，下帧再取结果）
        scheduleDebounced(provider, query);
        return local;
    }

    // 防抖调度：同一 query 300ms 内只触发一次；新 query 取消旧任务
    private static void scheduleDebounced(BcdSemanticProvider provider, String query) {
        // query 没变且已有任务在等：不重复调度
        if (query.equals(pendingQuery) && debounceTask != null && !debounceTask.isDone()) {
            return;
        }
        pendingQuery = query;
        // 取消上一个未完成的防抖任务
        java.util.concurrent.ScheduledFuture<?> old = debounceTask;
        if (old != null) {
            old.cancel(false);
        }
        debounceTask = BcdExecutors.scheduled().schedule(
                () -> runInference(provider, query),
                DEBOUNCE_MS, TimeUnit.MILLISECONDS);
    }

    // 在计算线程池执行推理，带 500ms 超时
    private static void runInference(BcdSemanticProvider provider, String query) {
        try {
            Future<List<String>> future = BcdExecutors.compute().submit(() -> {
                try {
                    return provider.suggest(query, 20);
                } catch (Throwable ignored) {
                    return List.of();
                }
            });
            List<String> keys = future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            // 空结果也要入缓存：否则同一查询在本地无结果时会被每帧重新排队，
            // 变成「每 300ms 跑一次推理」的隐性 CPU 占用
            RESULT_CACHE.set(new CachedResult(query, keys == null ? List.of() : keys));
        } catch (Throwable ignored) {
            // 超时或异常：静默退回本地搜索，不记日志避免刷屏
        }
    }

    // 把语义结果合并到本地结果里（去重、限长、只取池子里有的）
    private static List<LexiconEntry> merge(List<LexiconEntry> pool, List<LexiconEntry> local,
                                            List<String> keys, int limit) {
        try {
            Set<String> seen = new HashSet<>();
            for (LexiconEntry e : local) {
                seen.add(LexiconManager.keyLower(e));
            }
            List<LexiconEntry> out = new ArrayList<>(local);
            for (String key : keys) {
                if (out.size() >= limit) {
                    break;
                }
                if (key == null) {
                    continue;
                }
                String k = key.toLowerCase(Locale.ROOT);
                if (!seen.add(k)) {
                    continue;
                }
                LexiconEntry e = LexiconManager.lookup(k);
                if (e != null && pool.contains(e)) {
                    out.add(e);
                }
            }
            return out;
        } catch (Throwable ignored) {
            return local;
        }
    }

    // JVM 可用内存（MB）：max - used
    private static long availableMemoryMb() {
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        long avail = rt.maxMemory() - used;
        return avail / (1024 * 1024);
    }
}
