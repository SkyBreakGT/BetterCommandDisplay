package com.bcd.bettercommanddisplay.corpus;

public record BcdCorpusChunk(int id, String source, String heading, String text, int order) {

    public BcdCorpusChunk {
        if (source == null) {
            source = "";
        }
        if (heading == null) {
            heading = "";
        }
        if (text == null) {
            text = "";
        }
    }

    public String embedText() {
        return heading.isEmpty() ? text : heading + "\n" + text;
    }

    public String preview(int max) {
        String oneLine = text.replace('\n', ' ').replaceAll("\\s{2,}", " ").trim();
        String prefix = heading.isEmpty() ? "" : "[" + heading + "] ";
        String s = prefix + oneLine;
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
