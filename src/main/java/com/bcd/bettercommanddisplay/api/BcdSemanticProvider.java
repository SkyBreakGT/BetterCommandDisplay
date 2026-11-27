package com.bcd.bettercommanddisplay.api;

import java.util.List;

// 可选的语义检索扩展（LLM / 向量模型）。
// 主分支不带任何模型依赖：只有把实现了本接口的扩展包（如 bcd_llm_addon）放进 mods，
// 并通过 META-INF/services 注册，才会在本地检索没有结果时被调用。
// 实现方必须保证不联网、不阻塞超过 50ms，异常一律向上抛由主分支兜底
public interface BcdSemanticProvider {
    // 扩展是否就绪（模型是否加载完成）
    boolean available();

    // 返回额外候选的 key（与词库 key 同格式，如 "/give"、"minecraft:diamond_sword"），
    // 主分支会按 key 反查词库条目并合并进结果；返回 null 或空表示没有补充
    List<String> suggest(String query, int limit);
}
