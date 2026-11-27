package com.bcd.llmaddon;

import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.api.BcdApi.Entry;

import java.util.ArrayList;
import java.util.List;

// 词库向量缓存：把所有词库条目预先算成 embedding，搜索时只算 query 的 embedding，
// 再做余弦相似度取 top-k。词库重载后调用 refresh() 重建缓存。
// 向量化用「key + 中文释义」而不是只算 key：实测「给我钻石剑」对 minecraft:diamond_sword
// 只有 0.48，对「钻石剑」有 0.87，带释义后才能真正命中中文自然语言查询。
public final class EmbeddingStore {
    // 相似度下限：低于它的候选语义上基本无关（实测无关词普遍 0.25~0.45），
    // 宁可不给建议，也不要把「kill」塞给「给我钻石剑」这种查询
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

    // 重建全部词库条目的 embedding；在后台线程调用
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
                // 单条 embedding 失败跳过，不影响整体
            }
        }
        entries = out;
    }

    // 单条文本向量化：供语料检索（RAG）重排使用。
    // 模型未就绪或推理失败时返回 null，调用方退回关键词检索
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

    // 维度只需探一次：模型固定输出 512 维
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
            // 模型异常时返回 0，调用方按不可用处理
        }
        return 0;
    }

    // 向量化文本：key + 释义（释义为空时只留 key）
    private static String embedText(Entry e) {
        String value = e.value();
        return value == null || value.isBlank() ? e.key() : e.key() + " " + value;
    }

    // 返回与 query 最相似的 limit 个词库 key；低于阈值的直接丢弃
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

    // 换模型时释放旧会话与向量缓存，避免 ONNX 原生内存叠加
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
