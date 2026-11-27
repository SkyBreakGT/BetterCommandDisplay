package com.bcd.bettercommanddisplay.client;

// 聊天输入清洗：中文输入法打出的全角斜杠/空格转半角；粘贴网页内容时剔除零宽字符、
// 换行与控制符，避免一条看似正常的指令里混入不可见字符导致发送失败
public final class BcdInputSanitizer {
    private static final int MAX_CHARS = 4096;
    // 剪贴板可以比输入框长得多，但仍设上限，避免一次复制整屏聊天记录时产生超大字符串
    private static final int MAX_MULTILINE_CHARS = 65536;

    private BcdInputSanitizer() {
    }

    public static String clean(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            // 零宽空格/连接符/BOM：网页复制常见，肉眼不可见但会让指令解析失败
            if (c == '\u200B' || c == '\u200C' || c == '\u200D'
                    || c == '\uFEFF' || c == '\u2060') {
                continue;
            }
            // 换行/制表转空格：一条聊天里不能有真正的换行
            if (c == '\n' || c == '\r' || c == '\t') {
                sb.append(' ');
                continue;
            }
            // 其它控制符直接丢弃（保留 § 格式符，复制保留格式时仍可用）
            if (c < 0x20 && c != '\u00A7') {
                continue;
            }
            if (c == '\uFF0F') {
                sb.append('/');
            } else if (c == '\u3000') {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        String out = sb.toString().trim();
        // 单独粘贴一个全角斜杠时 trim 不会去掉空格，这里保留其它内容原样
        if (out.length() > MAX_CHARS) {
            out = out.substring(0, MAX_CHARS);
        }
        return out;
    }

    // 多行文本（聊天记录复制）清洗：保留换行，剔除零宽字符与控制符。
    // 聊天内容来自服务端（不可信），不能把不可见字符原样带进系统剪贴板
    public static String cleanMultiline(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u200B' || c == '\u200C' || c == '\u200D'
                    || c == '\uFEFF' || c == '\u2060') {
                continue;
            }
            if (c == '\r') {
                continue;
            }
            if (c == '\t') {
                sb.append(' ');
                continue;
            }
            if (c < 0x20 && c != '\n' && c != '\u00A7') {
                continue;
            }
            if (c == '\uFF0F') {
                sb.append('/');
            } else {
                sb.append(c);
            }
        }
        String out = sb.toString().trim();
        return out.length() > MAX_MULTILINE_CHARS ? out.substring(0, MAX_MULTILINE_CHARS) : out;
    }

    // 输入法逐字输入时的单字符归一化：返回 null 表示原样交给输入框
    public static Character normalizeChar(char c) {
        if (c == '\uFF0F') {
            return '/';
        }
        if (c == '\u3000') {
            return ' ';
        }
        return null;
    }
}
