package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.suggest.CommandTreeHelper;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class BcdHiddenEntities {
    private static final int MAX_ADD = 300;

    private BcdHiddenEntities() {
    }

    public static Suggestions merge(String input, Suggestions original) {
        if (original == null || input == null || !input.startsWith("/")) {
            return original;
        }
        if (!BcdConfig.SHOW_HIDDEN_ENTITIES.get()) {
            return original;
        }
        if (!entityContext(input)) {
            return original;
        }
        StringRange range = original.getRange();
        int end = Math.min(range.getEnd(), input.length());
        if (range.getStart() > end) {
            return original;
        }
        String partial = input.substring(range.getStart(), end).toLowerCase(Locale.ROOT);
        List<Suggestion> list = new ArrayList<>(original.getList());
        Set<String> seen = new HashSet<>();
        for (Suggestion s : list) {
            seen.add(s.getText().toLowerCase(Locale.ROOT));
        }
        int added = 0;
        for (ResourceLocation id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
            if (added >= MAX_ADD) {
                break;
            }
            String text = suggestionText(id, partial);
            if (text == null) {
                continue;
            }
            if (!seen.add(text.toLowerCase(Locale.ROOT))) {
                continue;
            }
            list.add(new Suggestion(range, text));
            added++;
        }
        return added == 0 ? original : new Suggestions(range, list);
    }

    private static boolean entityContext(String input) {
        if (input.contains("type=")) {
            return true;
        }
        try {
            if (CommandTreeHelper.currentArgumentType(input).contains("实体ID")) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        String body = input.substring(1).trim().toLowerCase(Locale.ROOT);
        return body.equals("summon") || body.startsWith("summon ")
                || body.endsWith(" run summon") || body.contains(" run summon ");
    }

    public static List<String> matchingEntities(String partial) {
        List<String> out = new ArrayList<>();
        String p = partial == null ? "" : partial.toLowerCase(Locale.ROOT);
        for (ResourceLocation id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
            String text = suggestionText(id, p);
            if (text != null) {
                out.add(text);
                if (out.size() >= MAX_ADD) {
                    break;
                }
            }
        }
        return out;
    }

    private static String suggestionText(ResourceLocation id, String partial) {
        String path = id.getPath().toLowerCase(Locale.ROOT);
        boolean vanilla = "minecraft".equals(id.getNamespace());
        if (partial.indexOf(':') >= 0) {
            String full = id.toString().toLowerCase(Locale.ROOT);
            return full.startsWith(partial) ? id.toString() : null;
        }
        boolean hit = path.startsWith(partial) || (!vanilla && id.toString().toLowerCase(Locale.ROOT).startsWith(partial));
        if (!hit) {
            return null;
        }
        return vanilla ? id.getPath() : id.toString();
    }
}
