package com.bcd.bettercommanddisplay.suggest;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

final class BcdSearchIndex {
    private static final int LRU_CAP = 50;
    private static final int MAX_CANDIDATES = 4000;
    private static final int MAX_TEXT = 64;

    private static volatile Snapshot CURRENT;
    private static final AtomicBoolean BUILDING = new AtomicBoolean();
    private static volatile int failedRev = -1;

    private BcdSearchIndex() {
    }

    private static final class Node {
        Map<Character, Node> next;
        IntList docs;
    }

    private static final class IntList {
        private int[] data = new int[4];
        private int size;

        void add(int v) {
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            data[size++] = v;
        }

        int size() {
            return size;
        }

        int last() {
            return size == 0 ? -1 : data[size - 1];
        }

        int[] toArray() {
            return Arrays.copyOf(data, size);
        }
    }

    private static final class Snapshot {
        final int rev;
        final LexiconEntry[] entries;
        final String[] keys;
        final String[] values;
        final Map<String, int[]> postings;
        final Node root;
        final Map<String, List<LexiconEntry>> cache = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, List<LexiconEntry>> eldest) {
                return size() > LRU_CAP;
            }
        };

        Snapshot(int rev, LexiconEntry[] entries, String[] keys, String[] values,
                 Map<String, int[]> postings, Node root) {
            this.rev = rev;
            this.entries = entries;
            this.keys = keys;
            this.values = values;
            this.postings = postings;
            this.root = root;
        }
    }

    static List<LexiconEntry> rank(List<LexiconEntry> pool, String q, int limit) {
        Snapshot s = current();
        if (s == null) {
            return null;
        }
        if (pool.isEmpty()) {
            return new ArrayList<>();
        }
        boolean full = sameAsSnapshot(s, pool);
        Set<LexiconEntry> allowed = null;
        int poolSig = 1;
        if (!full) {
            allowed = Collections.newSetFromMap(new IdentityHashMap<>());
            for (LexiconEntry e : pool) {
                allowed.add(e);
                poolSig = poolSig * 31 + System.identityHashCode(e);
            }
        }
        String cacheKey = s.rev + "|" + BcdSearchWeights.version() + "|" + BcdSearchWeights.mode() + "|" + limit + "|"
                + (full ? "F" : Integer.toHexString(poolSig)) + "|" + q;
        synchronized (s.cache) {
            List<LexiconEntry> hit = s.cache.get(cacheKey);
            if (hit != null) {
                return hit;
            }
        }
        List<LexiconEntry> out = compute(s, q, limit, allowed);
        List<LexiconEntry> frozen = Collections.unmodifiableList(out);
        synchronized (s.cache) {
            s.cache.put(cacheKey, frozen);
        }
        return frozen;
    }

    private static List<LexiconEntry> compute(Snapshot s, String q, int limit, Set<LexiconEntry> allowed) {
        List<BcdSmartSearch.Scored> hits = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (int doc : candidates(s, q)) {
            if (!seen.add(doc)) {
                continue;
            }
            LexiconEntry e = s.entries[doc];
            if (allowed != null && !allowed.contains(e)) {
                continue;
            }
            int score = BcdSmartSearch.scoreFor(s.keys[doc], s.values[doc], e.key(), q);
            if (score > 0) {
                hits.add(new BcdSmartSearch.Scored(e, score, doc));
            }
        }
        if (hits.isEmpty()) {
            for (int doc = 0; doc < s.entries.length; doc++) {
                String key = s.keys[doc];
                String value = s.values[doc];
                if (!key.contains(q) && (value.isEmpty() || !value.contains(q))) {
                    continue;
                }
                LexiconEntry e = s.entries[doc];
                if (allowed != null && !allowed.contains(e)) {
                    continue;
                }
                int score = BcdSmartSearch.scoreFor(key, value, e.key(), q);
                if (score > 0) {
                    hits.add(new BcdSmartSearch.Scored(e, score, doc));
                }
            }
        }
        if (hits.isEmpty() && q.length() > 2) {
            for (int doc = 0; doc < s.entries.length; doc++) {
                int score = BcdSmartSearch.approxScore(s.keys[doc], q);
                if (score <= 0) {
                    continue;
                }
                LexiconEntry e = s.entries[doc];
                if (allowed != null && !allowed.contains(e)) {
                    continue;
                }
                hits.add(new BcdSmartSearch.Scored(e, score, doc));
            }
        }
        return BcdSmartSearch.pick(hits, limit);
    }

    private static int[] candidates(Snapshot s, String q) {
        IntList out = new IntList();
        Set<Integer> seen = new HashSet<>();
        addPosting(s, q, out, seen);
        addTrie(s, q, out, seen);
        for (String token : q.split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            for (String alias : BcdSmartSearch.expandAlias(token)) {
                addPosting(s, alias, out, seen);
                addTrie(s, alias, out, seen);
                if (out.size() >= MAX_CANDIDATES) {
                    break;
                }
            }
            if (token.length() > 2 && BcdSmartSearch.cjk(token)) {
                for (int i = 0; i + 2 <= token.length(); i++) {
                    addPosting(s, token.substring(i, i + 2), out, seen);
                }
            }
            if (out.size() >= MAX_CANDIDATES) {
                break;
            }
        }
        return out.toArray();
    }

    private static void addPosting(Snapshot s, String key, IntList out, Set<Integer> seen) {
        if (key == null || key.isEmpty()) {
            return;
        }
        int[] docs = s.postings.get(key);
        if (docs == null) {
            return;
        }
        for (int doc : docs) {
            if (out.size() >= MAX_CANDIDATES) {
                return;
            }
            if (seen.add(doc)) {
                out.add(doc);
            }
        }
    }

    private static void addTrie(Snapshot s, String key, IntList out, Set<Integer> seen) {
        Node n = s.root;
        for (int i = 0; i < key.length() && n != null; i++) {
            n = n.next.get(key.charAt(i));
        }
        if (n == null || n.docs == null) {
            return;
        }
        int[] docs = n.docs.toArray();
        for (int doc : docs) {
            if (out.size() >= MAX_CANDIDATES) {
                return;
            }
            if (seen.add(doc)) {
                out.add(doc);
            }
        }
    }

    private static Snapshot current() {
        int rev = LexiconManager.version();
        Snapshot s = CURRENT;
        if (s != null && s.rev == rev) {
            return s;
        }
        if (failedRev == rev) {
            return null;
        }
        List<LexiconEntry> snap = LexiconManager.snapshot();
        if (!com.bcd.bettercommanddisplay.client.BcdMemoryGuard.allowSearchIndex(snap.size())) {
            if (failedRev != rev) {
                failedRev = rev;
                com.bcd.bettercommanddisplay.client.BcdMemoryGuard.reportSkip("搜索索引构建",
                        (long) snap.size() * 2 / 1024);
            }
            return null;
        }
        if (BUILDING.compareAndSet(false, true)) {
            com.bcd.bettercommanddisplay.client.BcdExecutors.runCompute(() -> {
                try {
                    CURRENT = build(rev, snap);
                    BetterCommandDisplay.LOGGER.info("[BCD] 搜索索引重建完成：{} 条", CURRENT.entries.length);
                } catch (Throwable e) {
                    failedRev = rev;
                    BetterCommandDisplay.LOGGER.warn("[BCD] 搜索索引构建失败，继续使用全表匹配：{}", e.toString());
                } finally {
                    BUILDING.set(false);
                }
            });
        }
        return null;
    }

    private static Snapshot build(int rev, List<LexiconEntry> snapshot) {
        int n = snapshot.size();
        LexiconEntry[] entries = new LexiconEntry[n];
        String[] keys = new String[n];
        String[] values = new String[n];
        Map<String, IntList> map = new HashMap<>(Math.max(64, n * 4));
        Node root = new Node();
        for (int i = 0; i < n; i++) {
            LexiconEntry e = snapshot.get(i);
            entries[i] = e;
            String key = e.key().toLowerCase(Locale.ROOT);
            if (key.startsWith("/")) {
                key = key.substring(1);
            }
            String value = e.value() == null ? "" : e.value().toLowerCase(Locale.ROOT);
            keys[i] = key;
            values[i] = value;
            indexText(map, key, i);
            indexText(map, value, i);
            insertTrie(root, key, i);
        }
        Map<String, int[]> postings = new HashMap<>(map.size() * 2);
        for (Map.Entry<String, IntList> en : map.entrySet()) {
            postings.put(en.getKey(), en.getValue().toArray());
        }
        return new Snapshot(rev, entries, keys, values, postings, root);
    }

    private static void insertTrie(Node root, String key, int doc) {
        if (key.isEmpty() || key.length() > 96) {
            return;
        }
        Node n = root;
        for (int i = 0; i < key.length(); i++) {
            if (n.next == null) {
                n.next = new HashMap<>(4);
            }
            n = n.next.computeIfAbsent(key.charAt(i), c -> new Node());
            if (n.docs == null) {
                n.docs = new IntList();
            }
            n.docs.add(doc);
        }
    }

    private static void indexText(Map<String, IntList> map, String text, int doc) {
        if (text.isEmpty()) {
            return;
        }
        String t = text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
        add(map, t, doc);
        int n = t.length();
        int i = 0;
        while (i < n) {
            char c = t.charAt(i);
            if (isWord(c)) {
                int j = i + 1;
                while (j < n && isWord(t.charAt(j))) {
                    j++;
                }
                if (j - i >= 2) {
                    add(map, t.substring(i, j), doc);
                }
                i = j;
            } else {
                if (isCjk(c)) {
                    add(map, String.valueOf(c), doc);
                    if (i + 1 < n && isCjk(t.charAt(i + 1))) {
                        add(map, t.substring(i, i + 2), doc);
                    }
                }
                i++;
            }
        }
    }

    private static void add(Map<String, IntList> map, String token, int doc) {
        IntList list = map.computeIfAbsent(token, k -> new IntList());
        if (list.size() == 0 || list.last() != doc) {
            list.add(doc);
        }
    }

    private static boolean isWord(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_';
    }

    private static boolean isCjk(char c) {
        return c >= 0x4E00 && c <= 0x9FFF;
    }

    private static boolean sameAsSnapshot(Snapshot s, List<LexiconEntry> pool) {
        if (pool.size() != s.entries.length) {
            return false;
        }
        for (int i = 0; i < pool.size(); i++) {
            if (pool.get(i) != s.entries[i]) {
                return false;
            }
        }
        return true;
    }
}
