package com.bcd.bettercommanddisplay.api;

import java.util.List;

@FunctionalInterface
public interface BcdParameterProvider {
    List<String> provideParameters(String commandPath, String currentArg);
}
