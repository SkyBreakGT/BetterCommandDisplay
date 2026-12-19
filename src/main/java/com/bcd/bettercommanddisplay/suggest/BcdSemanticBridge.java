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

final class BcdSemanticBridge {
    private BcdSemanticBridge() {
    }

    private static final long DEBOUNCE_MS = 300;
    private static final long TIMEOUT_MS = 500;
    private static final long MEM_FUSE_MB = 100;

    private static volatile String pendingQuery = null;
    private static final AtomicReference<CachedResult> RESULT_CACHE = new AtomicReference<>(null);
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

        if (availableMemoryMb() < MEM_FUSE_MB) {
            return local;
        }

        CachedResult cached = RESULT_CACHE.get();
        if (cached != null && query.equals(cached.query)) {
            return merge(pool, local, cached.keys, limit);
        }

        scheduleDebounced(provider, query);
        return local;
    }

    private static void scheduleDebounced(BcdSemanticProvider provider, String query) {
        if (query.equals(pendingQuery) && debounceTask != null && !debounceTask.isDone()) {
            return;
        }
        pendingQuery = query;
        java.util.concurrent.ScheduledFuture<?> old = debounceTask;
        if (old != null) {
            old.cancel(false);
        }
        debounceTask = BcdExecutors.scheduled().schedule(
                () -> runInference(provider, query),
                DEBOUNCE_MS, TimeUnit.MILLISECONDS);
    }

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
            RESULT_CACHE.set(new CachedResult(query, keys == null ? List.of() : keys));
        } catch (Throwable ignored) {
        }
    }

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

    private static long availableMemoryMb() {
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        long avail = rt.maxMemory() - used;
        return avail / (1024 * 1024);
    }
}
