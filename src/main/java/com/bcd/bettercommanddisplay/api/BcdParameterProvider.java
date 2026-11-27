package com.bcd.bettercommanddisplay.api;

import java.util.List;

// 参数提供者：第三方模组为某个指令的参数位动态推送候选值。
// 例如某模组注册了 /foo bar <player>，可以为 player 参数位返回在线玩家列表。
// commandPath 是去掉首 / 的完整指令路径（如 "foo bar"），currentArg 是当前正在输入的参数片段。
// 返回的候选值会与 BCD 自身词库/指令树结果合并展示；返回空列表或 null 表示无补充。
// 实现必须线程安全且快速返回（每次按键都会调用，超时会被限流跳过）。
@FunctionalInterface
public interface BcdParameterProvider {
    List<String> provideParameters(String commandPath, String currentArg);
}
