package com.bcd.bettercommanddisplay.api;

// 可选的向量化扩展（v7.0 §3.1 RAG 向量重排）。
// 主分支不带任何模型依赖：只有装了实现本接口的扩展包（如 bcd_llm_addon 的 BGE 模型）
// 且模型加载完成后，语料检索才会启用向量重排；否则纯关键词检索照常工作。
//
// 实现约定：
//   1. embed 必须是线程安全且可重入的；
//   2. 返回定长向量（与 dimension() 一致），内部自行归一化，主分支直接算余弦；
//   3. 模型未就绪时 available() 返回 false，embed 不应被调用；
//   4. 单次调用应控制在 100ms 内，主分支在后台线程批量调用。
public interface BcdEmbeddingProvider {

    boolean available();

    int dimension();

    float[] embed(String text);
}
