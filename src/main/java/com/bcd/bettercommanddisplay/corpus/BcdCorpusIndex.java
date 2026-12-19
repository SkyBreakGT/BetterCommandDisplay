package com.bcd.bettercommanddisplay.corpus;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.client.BcdExecutors;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BcdCorpusIndex {

    private static final Pattern TOKEN = Pattern.compile("[\\p{IsHan}\\p{L}\\p{N}_]+");
    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final double HEADING_BOOST = 3.0;
    private static volatile Index current = Index.EMPTY;
    private static volatile boolean loading;
    private static volatile float[][] vectors;
    private static volatile String pendingQuery;
    private static final int QUERY_CACHE_SIZE = 8;
    private static final java.util.LinkedHashMap<String, float[]> QUERY_CACHE =
            new java.util.LinkedHashMap<>(16, 0.75f, true);
    private static final java.util.concurrent.atomic.AtomicBoolean VECTOR_PENDING =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final int VECTOR_MAGIC = 0x42434456;
    private static final int VECTOR_VERSION = 1;
    private static final int MAX_DIM = 4096;
    private static final java.nio.file.Path VECTOR_FILE =
            com.bcd.bettercommanddisplay.corpus.BcdCorpusLoader.dir().resolve(".vectors.bin");

    private BcdCorpusIndex() {
    }

    public record Hit(BcdCorpusChunk chunk, int score) {
    }

    public static int size() {
        return current.chunks.size();
    }

    public static boolean ready() {
        return !current.chunks.isEmpty();
    }

    public static void rebuildAsync() {
        if (loading) {
            return;
        }
        loading = true;
        try {
            BcdExecutors.runIo(() -> {
                try {
                    rebuild();
                } finally {
                    loading = false;
                }
            });
        } catch (Throwable t) {
            loading = false;
            BetterCommandDisplay.LOGGER.warn("[BCD] 语料索引调度失败：{}", t.toString());
        }
    }

    public static synchronized void rebuild() {
        long start = System.currentTimeMillis();
        List<BcdCorpusChunk> chunks = BcdCorpusLoader.loadAll();
        current = build(chunks);
        vectors = null;
        synchronized (QUERY_CACHE) {
            QUERY_CACHE.clear();
        }
        if (!chunks.isEmpty()) {
            BetterCommandDisplay.LOGGER.info("[BCD] 语料索引完成：{} 块，耗时 {} ms",
                    chunks.size(), System.currentTimeMillis() - start);
            buildVectorsAsync(chunks);
        }
    }

    public static List<Hit> search(String query, int limit) {
        if (query == null || query.isBlank() || limit <= 0) {
            return List.of();
        }
        Index idx = current;
        List<Hit> base = searchKeyword(idx, query, Math.max(limit * 5, limit));
        float[][] vec = vectors;
        com.bcd.bettercommanddisplay.api.BcdEmbeddingProvider provider =
                com.bcd.bettercommanddisplay.api.BcdApi.embeddingProvider();
        if (base.isEmpty() || vec == null || vec.length != idx.chunks.size()
                || provider == null || !provider.available()) {
            return top(base, limit);
        }
        float[] qv = queryVector(query);
        if (qv == null) {
            if (vectors == null && provider.available()) {
                buildVectorsAsync(idx.chunks);
            }
            return top(base, limit);
        }
        int maxBm = Math.max(1, base.get(0).score());
        List<Hit> fused = new ArrayList<>(base.size());
        for (Hit h : base) {
            int id = h.chunk().id();
            if (id < 0 || id >= vec.length || vec[id] == null) {
                fused.add(h);
                continue;
            }
            double kw = (double) h.score() / maxBm;
            double cos = cosine(qv, vec[id]);
            double score = 0.4 * kw + 0.6 * Math.max(0, cos);
            fused.add(new Hit(h.chunk(), (int) Math.round(score * 1000)));
        }
        fused.sort((a, b) -> Integer.compare(b.score(), a.score()));
        return top(fused, limit);
    }

    private static List<Hit> top(List<Hit> list, int limit) {
        return list.size() > limit ? List.copyOf(list.subList(0, limit)) : List.copyOf(list);
    }

    private static List<Hit> searchKeyword(Index idx, String query, int limit) {
        if (idx.chunks.isEmpty() || query == null || query.isBlank() || limit <= 0) {
            return List.of();
        }
        List<String> tokens = tokenize(query);
        if (tokens.isEmpty()) {
            return List.of();
        }
        int n = idx.chunks.size();
        double[] scores = new double[n];
        boolean[] hit = new boolean[n];
        for (String token : tokens) {
            int[] post = idx.postings.get(token);
            if (post == null) {
                continue;
            }
            int df = post.length / 2;
            double idf = Math.log(1.0 + (n - df + 0.5) / (df + 0.5));
            for (int i = 0; i < post.length; i += 2) {
                int id = post[i];
                int tf = post[i + 1];
                double norm = 1.0 - B + B * (idx.lengths[id] / idx.avgLen);
                double s = idf * (tf * (K1 + 1.0)) / (tf + K1 * norm);
                if (idx.headings[id].contains(token)) {
                    s += idf * HEADING_BOOST;
                }
                scores[id] += s;
                hit[id] = true;
            }
        }
        List<Hit> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (hit[i] && scores[i] > 0) {
                out.add(new Hit(idx.chunks.get(i), (int) Math.round(scores[i] * 100)));
            }
        }
        if (out.isEmpty()) {
            return List.of();
        }
        out.sort((a, b) -> Integer.compare(b.score(), a.score()));
        return out.size() > limit ? List.copyOf(out.subList(0, limit)) : List.copyOf(out);
    }

    private static void buildVectorsAsync(List<BcdCorpusChunk> chunks) {
        com.bcd.bettercommanddisplay.api.BcdEmbeddingProvider provider =
                com.bcd.bettercommanddisplay.api.BcdApi.embeddingProvider();
        if (provider == null || !provider.available()) {
            return;
        }
        if (!VECTOR_PENDING.compareAndSet(false, true)) {
            return;
        }
        try {
            BcdExecutors.runIo(() -> {
                try {
                    buildVectors(chunks, provider);
                } finally {
                    VECTOR_PENDING.set(false);
                }
            });
        } catch (Throwable t) {
            VECTOR_PENDING.set(false);
            BetterCommandDisplay.LOGGER.warn("[BCD] 语料向量任务调度失败：{}", t.toString());
        }
    }

    private static void buildVectors(List<BcdCorpusChunk> chunks,
                                     com.bcd.bettercommanddisplay.api.BcdEmbeddingProvider provider) {
        try {
            int dim = provider.dimension();
            if (dim <= 0 || dim > MAX_DIM) {
                return;
            }
            float[][] cached = loadVectors(chunks, dim);
            if (cached != null) {
                if (current.chunks == chunks) {
                    vectors = cached;
                }
                BetterCommandDisplay.LOGGER.info("[BCD] 语料向量缓存命中：{} 块 × {} 维", chunks.size(), dim);
                return;
            }
            float[][] out = new float[chunks.size()][];
            for (int i = 0; i < chunks.size(); i++) {
                if (current.chunks != chunks) {
                    return;
                }
                try {
                    out[i] = provider.embed(chunks.get(i).embedText());
                } catch (Throwable ignored) {
                    out[i] = null;
                }
            }
            if (current.chunks != chunks) {
                return;
            }
            vectors = out;
            saveVectors(chunks, out, dim);
            BetterCommandDisplay.LOGGER.info("[BCD] 语料向量完成：{} 块 × {} 维", chunks.size(), dim);
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 语料向量计算失败：{}", t.toString());
        }
    }

    private static float[] queryVector(String query) {
        synchronized (QUERY_CACHE) {
            float[] v = QUERY_CACHE.get(query);
            if (v != null) {
                return v;
            }
        }
        com.bcd.bettercommanddisplay.api.BcdEmbeddingProvider provider =
                com.bcd.bettercommanddisplay.api.BcdApi.embeddingProvider();
        if (provider == null || !provider.available()) {
            return null;
        }
        if (query.equals(pendingQuery)) {
            return null;
        }
        pendingQuery = query;
        BcdExecutors.runIo(() -> {
            try {
                float[] v = provider.embed(query);
                if (v == null) {
                    return;
                }
                synchronized (QUERY_CACHE) {
                    QUERY_CACHE.put(query, v);
                    while (QUERY_CACHE.size() > QUERY_CACHE_SIZE) {
                        java.util.Iterator<String> it = QUERY_CACHE.keySet().iterator();
                        if (it.hasNext()) {
                            it.next();
                            it.remove();
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (query.equals(pendingQuery)) {
                    pendingQuery = null;
                }
            }
        });
        return null;
    }

    private static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0;
        }
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        if (na == 0 || nb == 0) {
            return 0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static long fingerprint(List<BcdCorpusChunk> chunks) {
        long fp = 1125899906842597L;
        for (BcdCorpusChunk c : chunks) {
            fp = 31 * fp + c.embedText().hashCode();
            fp = 31 * fp + c.heading().hashCode();
        }
        fp = 31 * fp + chunks.size();
        return fp;
    }

    private static float[][] loadVectors(List<BcdCorpusChunk> chunks, int dim) {
        if (!java.nio.file.Files.isRegularFile(VECTOR_FILE)) {
            return null;
        }
        try (java.io.DataInputStream in = new java.io.DataInputStream(
                new java.io.BufferedInputStream(java.nio.file.Files.newInputStream(VECTOR_FILE)))) {
            if (in.readInt() != VECTOR_MAGIC || in.readByte() != VECTOR_VERSION) {
                return null;
            }
            int count = in.readInt();
            int d = in.readInt();
            long fp = in.readLong();
            if (count != chunks.size() || d != dim || fp != fingerprint(chunks)) {
                return null;
            }
            float[][] out = new float[count][];
            for (int i = 0; i < count; i++) {
                float[] v = new float[d];
                for (int j = 0; j < d; j++) {
                    v[j] = in.readFloat();
                }
                out[i] = v;
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void saveVectors(List<BcdCorpusChunk> chunks, float[][] data, int dim) {
        java.nio.file.Path tmp = VECTOR_FILE.resolveSibling(".vectors.tmp");
        try {
            java.nio.file.Files.createDirectories(VECTOR_FILE.getParent());
            try (java.io.DataOutputStream out = new java.io.DataOutputStream(
                    new java.io.BufferedOutputStream(java.nio.file.Files.newOutputStream(tmp)))) {
                out.writeInt(VECTOR_MAGIC);
                out.writeByte(VECTOR_VERSION);
                out.writeInt(chunks.size());
                out.writeInt(dim);
                out.writeLong(fingerprint(chunks));
                for (float[] v : data) {
                    for (int j = 0; j < dim; j++) {
                        out.writeFloat(v == null || j >= v.length ? 0f : v[j]);
                    }
                }
            }
            java.nio.file.Files.move(tmp, VECTOR_FILE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 语料向量缓存写入失败：{}", t.toString());
        }
    }

    private static final class Index {
        static final Index EMPTY = new Index(List.of(), Map.of(), new int[0], new String[0], 1.0);
        final List<BcdCorpusChunk> chunks;
        final Map<String, int[]> postings;
        final int[] lengths;
        final String[] headings;
        final double avgLen;

        Index(List<BcdCorpusChunk> chunks, Map<String, int[]> postings,
              int[] lengths, String[] headings, double avgLen) {
            this.chunks = chunks;
            this.postings = postings;
            this.lengths = lengths;
            this.headings = headings;
            this.avgLen = avgLen;
        }
    }

    private static Index build(List<BcdCorpusChunk> chunks) {
        if (chunks.isEmpty()) {
            return Index.EMPTY;
        }
        Map<String, IntList> tmp = new HashMap<>();
        int[] lengths = new int[chunks.size()];
        String[] headings = new String[chunks.size()];
        long total = 0;
        for (int i = 0; i < chunks.size(); i++) {
            BcdCorpusChunk c = chunks.get(i);
            List<String> tokens = tokenize(c.embedText());
            lengths[i] = tokens.size();
            headings[i] = c.heading().toLowerCase(Locale.ROOT);
            total += tokens.size();
            if (tokens.isEmpty()) {
                continue;
            }
            Map<String, Integer> tf = new HashMap<>();
            for (String t : tokens) {
                tf.merge(t, 1, Integer::sum);
            }
            for (Map.Entry<String, Integer> e : tf.entrySet()) {
                IntList list = tmp.computeIfAbsent(e.getKey(), k -> new IntList());
                list.add(i);
                list.add(e.getValue());
            }
        }
        Map<String, int[]> postings = new HashMap<>(tmp.size() * 2);
        tmp.forEach((k, v) -> postings.put(k, v.toArray()));
        double avg = chunks.isEmpty() ? 1.0 : Math.max(1.0, (double) total / chunks.size());
        return new Index(List.copyOf(chunks), Map.copyOf(postings), lengths, headings, avg);
    }

    static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        Matcher m = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String w = m.group();
            if (isHan(w)) {
                if (w.length() == 1) {
                    out.add(w);
                } else {
                    for (int i = 0; i + 2 <= w.length(); i++) {
                        out.add(w.substring(i, i + 2));
                    }
                }
            } else if (w.length() >= 2) {
                out.add(w);
            }
        }
        return out;
    }

    private static boolean isHan(String w) {
        char c = w.charAt(0);
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }

    private static final class IntList {
        private int[] a = new int[8];
        private int n;

        void add(int v) {
            if (n == a.length) {
                a = Arrays.copyOf(a, n * 2);
            }
            a[n++] = v;
        }

        int[] toArray() {
            return Arrays.copyOf(a, n);
        }
    }
}
