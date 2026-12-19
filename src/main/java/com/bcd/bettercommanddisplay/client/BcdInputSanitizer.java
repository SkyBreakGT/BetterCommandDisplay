package com.bcd.bettercommanddisplay.client;

public final class BcdInputSanitizer {
    private static final int MAX_CHARS = 4096;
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
            if (c == '\u200B' || c == '\u200C' || c == '\u200D'
                    || c == '\uFEFF' || c == '\u2060') {
                continue;
            }
            if (c == '\n' || c == '\r' || c == '\t') {
                sb.append(' ');
                continue;
            }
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
        if (out.length() > MAX_CHARS) {
            out = out.substring(0, MAX_CHARS);
        }
        return out;
    }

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
