package com.bcd.llmaddon;

import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.api.BcdApi.Entry;

import java.util.ArrayList;
import java.util.List;

public final class EmbeddingStore {
    private static final float MIN_SCORE = 0.55f;
    private record VecEntry(String key, float[] vec) {
    }

    private volatile List<VecEntry> entries = List.of();
    private final BgeModel model;
    private final BertTokenizer tokenizer;

    public EmbeddingStore(BgeModel model, BertTokenizer tokenizer) {
        this.model = model;
        this.tokenizer = tokenizer;
    }

    public void refresh() {
        List<Entry> lex = BcdApi.snapshot();
        List<VecEntry> out = new ArrayList<>(lex.size());
        for (Entry e : lex) {
            try {
                float[] vec = model.encode(tokenizer, embedText(e));
                if (vec != null) {
                    out.add(new VecEntry(e.key(), vec));
                }
            } catch (Throwable ignored) {
            }
        }
        entries = out;
    }

    public float[] embed(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return model.encode(tokenizer, text);
        } catch (Throwable t) {
            return null;
        }
    }

    private volatile int dim;

    public int dimension() {
        int d = dim;
        if (d > 0) {
            return d;
        }
        try {
            float[] probe = model.encode(tokenizer, "dimension");
            if (probe != null && probe.length > 0) {
                dim = probe.length;
                return dim;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static String embedText(Entry e) {
        String value = e.value();
        return value == null || value.isBlank() ? e.key() : e.key() + " " + value;
    }

    public List<String> search(String query, int limit) {
        float[] q;
        try {
            q = model.encode(tokenizer, query);
        } catch (Throwable t) {
            return List.of();
        }
        if (q == null) {
            return List.of();
        }
        List<VecEntry> snapshot = entries;
        List<Scored> scored = new ArrayList<>();
        for (VecEntry e : snapshot) {
            float score = cosine(q, e.vec());
            if (score >= MIN_SCORE) {
                scored.add(new Scored(e.key(), score));
            }
        }
        if (scored.isEmpty()) {
            return List.of();
        }
        scored.sort((a, b) -> Float.compare(b.score, a.score));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, scored.size()); i++) {
            out.add(scored.get(i).key);
        }
        return out;
    }

    public synchronized void dispose() {
        entries = List.of();
        try {
            model.close();
        } catch (Throwable ignored) {
        }
    }

    private static float cosine(float[] a, float[] b) {
        float dot = 0, na = 0, nb = 0;
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        float denom = (float) Math.sqrt(na) * (float) Math.sqrt(nb);
        return denom == 0 ? 0 : dot / denom;
    }

    private record Scored(String key, float score) {
    }
}
