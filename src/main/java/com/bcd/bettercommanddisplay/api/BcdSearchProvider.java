package com.bcd.bettercommanddisplay.api;

import java.util.List;

// 拓展包搜索能力（v7.0 被动注册机制）。
// 主分支搜索面板在本地词库结果之后并查所有已注册实现，按 score 降序合并；
// 单个实现超时/抛异常只记日志，不影响主分支本地搜索。
// 实现要求：search 必须是非阻塞的纯内存计算。需要网络或模型的拓展包
// 应自行维护后台缓存，search 只读缓存，禁止在调用线程里做 IO。
public interface BcdSearchProvider {

    // 稳定唯一标识
    String id();

    // query 为用户输入的原始片段（可能为空串，此时可实现方返回默认推荐）。
    // limit 为本次期望的最大条数，实现方可以少返回但不能超太多。
    List<Result> search(String query, int limit);

    // 一条搜索结果：value 是插入输入框/发送的文本，label 是显示名，
    // description 是补充说明（可空），score 越大越靠前（建议 0~1000）
    record Result(String label, String value, String description, int score) {
        public Result {
            if (label == null) {
                label = "";
            }
            if (value == null) {
                value = "";
            }
            if (description == null) {
                description = "";
            }
        }
    }
}
