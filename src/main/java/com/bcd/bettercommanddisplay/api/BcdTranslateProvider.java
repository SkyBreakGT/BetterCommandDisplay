package com.bcd.bettercommanddisplay.api;

import java.util.concurrent.CompletableFuture;

// 翻译服务提供者 SPI：主模组只负责"何时翻、怎么显示"，真正的翻译由扩展包实现
// （本地模型 / 在线 API / 中转代理都行）。没有注册任何提供者时，聊天翻译整体静默不生效。
// 约定：translate 必须异步返回，不得在渲染线程阻塞；from/to 为两位语言码，from 可能是 "auto"。
public interface BcdTranslateProvider {
    // 当前是否可用（模型未下载、API 未配置时返回 false）
    boolean available();

    // 翻译一条文本；失败时以异常完成，调用方会退回原文
    CompletableFuture<String> translate(String text, String from, String to);

    // 日志里显示的名字，便于排查是哪个提供者在工作
    default String name() {
        return "translate-provider";
    }
}
