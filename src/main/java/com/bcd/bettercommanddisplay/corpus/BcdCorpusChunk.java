package com.bcd.bettercommanddisplay.corpus;

// 语料分块（v7.0 §3.1 RAG 分块向量化的数据单元）。
// heading 是从 Markdown 标题/JSON title 继承下来的章节名，检索时一并参与打分，
// 保证「只记得章节名、不记得原文」时也能命中。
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

    // 送进向量模型/LLM 的文本：标题在前，帮助模型定位上下文
    public String embedText() {
        return heading.isEmpty() ? text : heading + "\n" + text;
    }

    // 结果列表里的一行摘要
    public String preview(int max) {
        String oneLine = text.replace('\n', ' ').replaceAll("\\s{2,}", " ").trim();
        String prefix = heading.isEmpty() ? "" : "[" + heading + "] ";
        String s = prefix + oneLine;
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
