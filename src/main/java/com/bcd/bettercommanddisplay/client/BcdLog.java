package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;

public final class BcdLog {
    private BcdLog() {
    }

    public static void command(String action, String command) {
        BcdExecutors.runIo(() -> BetterCommandDisplay.LOGGER.info("[BCD] {}：{}", action, masked(command)));
    }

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
