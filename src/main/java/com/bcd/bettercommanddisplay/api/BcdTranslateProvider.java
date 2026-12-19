package com.bcd.bettercommanddisplay.api;

import java.util.concurrent.CompletableFuture;

public interface BcdTranslateProvider {
    boolean available();

    CompletableFuture<String> translate(String text, String from, String to);

    default String name() {
        return "translate-provider";
    }
}
