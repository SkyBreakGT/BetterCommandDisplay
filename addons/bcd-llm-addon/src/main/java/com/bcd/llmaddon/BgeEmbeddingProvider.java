package com.bcd.llmaddon;

import com.bcd.bettercommanddisplay.api.BcdEmbeddingProvider;

public final class BgeEmbeddingProvider implements BcdEmbeddingProvider {

    @Override
    public boolean available() {
        return BgeSemanticProvider.active();
    }

    @Override
    public int dimension() {
        return BgeSemanticProvider.embeddingDimension();
    }

    @Override
    public float[] embed(String text) {
        return BgeSemanticProvider.encode(text);
    }
}
