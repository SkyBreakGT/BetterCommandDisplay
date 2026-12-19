package com.bcd.bettercommanddisplay.api;

public interface BcdEmbeddingProvider {

    boolean available();

    int dimension();

    float[] embed(String text);
}
