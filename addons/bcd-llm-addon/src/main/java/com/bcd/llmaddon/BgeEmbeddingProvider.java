package com.bcd.llmaddon;

import com.bcd.bettercommanddisplay.api.BcdEmbeddingProvider;

// 把 BGE 模型的向量化能力暴露给主分支的语料检索（v7.0 §3.1 向量重排）。
// 主分支只认 BcdEmbeddingProvider 接口：没装本扩展或模型未就绪时，
// 语料检索自动退回纯 BM25 关键词检索，不会报错也不会有空指针。
public final class BgeEmbeddingProvider implements BcdEmbeddingProvider {

    @Override
    public boolean available() {
        // 必须是「加载成功」而不是「文件存在」：否则主分支会对着未初始化的会话调推理
        return BgeSemanticProvider.active();
    }

    @Override
    public int dimension() {
        return BgeSemanticProvider.embeddingDimension();
    }

    @Override
    public float[] embed(String text) {
        return BgeSemanticProvider.encode(text);
    }
}
