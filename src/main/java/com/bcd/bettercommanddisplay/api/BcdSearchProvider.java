package com.bcd.bettercommanddisplay.api;

import java.util.List;

public interface BcdSearchProvider {

    String id();

    List<Result> search(String query, int limit);

    record Result(String label, String value, String description, int score) {
        public Result {
            if (label == null) {
                label = "";
            }
            if (value == null) {
                value = "";
            }
            if (description == null) {
                description = "";
            }
        }
    }
}
