package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;

// 指令日志脱敏：latest.log 常被玩家整份发给别人求助，默认只记根节点与长度，
// /login 密码、私密坐标、超长 NBT 不会原样落盘；排查问题时可打开 logCommandContent
public final class BcdLog {
    private BcdLog() {
    }

    public static void command(String action, String command) {
        // 日志写入走 IO 线程池：LOGGER.info 涉及字符串格式化与落盘，
        // 在指令发送的热路径上同步调用会阻塞主线程
        BcdExecutors.runIo(() -> BetterCommandDisplay.LOGGER.info("[BCD] {}：{}", action, masked(command)));
    }

    // 配置未就绪（极早期启动阶段）按默认「脱敏」处理，宁可少记也不泄露
    private static boolean full() {
        try {
            return BcdConfig.LOG_COMMAND_CONTENT.get();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String masked(String content) {
        String s = content == null ? "" : content;
        if (full()) {
            return s;
        }
        String t = s.trim();
        String root = "";
        if (t.startsWith("/")) {
            int sp = t.indexOf(' ');
            root = sp > 0 ? t.substring(0, sp) : t;
        } else {
            // 不带斜杠的裸指令（宏里常见）：只认第一段纯 ASCII 词，中文聊天内容一律不记
            int sp = t.indexOf(' ');
            String first = sp > 0 ? t.substring(0, sp) : t;
            if (isCommandWord(first)) {
                root = first;
            }
        }
        return (root.isEmpty() ? "" : root + " …") + "（长度 " + s.length() + "，已脱敏）";
    }

    private static boolean isCommandWord(String s) {
        if (s.isEmpty() || s.length() > 32) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }
}
