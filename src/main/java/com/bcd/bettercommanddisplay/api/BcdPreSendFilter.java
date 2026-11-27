package com.bcd.bettercommanddisplay.api;

// 发送前过滤器：在指令/聊天真正写入数据包之前改写或取消。
// 返回 null 表示取消本条发送；返回原串表示不处理；返回改写后的串会被用于实际发送
@FunctionalInterface
public interface BcdPreSendFilter {
    String filter(String text, boolean command);
}
