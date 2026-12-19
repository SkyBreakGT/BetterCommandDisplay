package com.bcd.bettercommanddisplay.api;

@FunctionalInterface
public interface BcdPreSendFilter {
    String filter(String text, boolean command);
}
