package com.bcd.bettercommanddisplay.api;

import java.util.List;

public interface BcdSemanticProvider {
    boolean available();

    List<String> suggest(String query, int limit);
}
