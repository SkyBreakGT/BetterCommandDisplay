package com.bcd.bettercommanddisplay.lexicon;

import java.util.List;

public record LexiconEntry(String key, String value, String type, List<String> nbtSchema,
                           List<String> idSegments, String detail) {
    // 归一化空字段：模板生成等调用方会传 null，防止序列化与宏判定处 NPE
    public LexiconEntry {
        if (value == null) {
            value = "";
        }
        if (nbtSchema == null) {
            nbtSchema = List.of();
        }
        if (idSegments == null) {
            idSegments = List.of();
        }
        if (detail == null) {
            detail = "";
        }
    }
}
