package com.bcd.bettercommanddisplay.lexicon;

import java.util.List;

public record LexiconEntry(String key, String value, String type, List<String> nbtSchema,
                           List<String> idSegments, String detail) {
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
