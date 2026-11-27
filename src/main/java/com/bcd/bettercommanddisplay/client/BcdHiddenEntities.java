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

// 强制显示隐藏实体：服务端指令树的实体参数只提示"可生成"实体，player / marker /
// 钓鱼竿浮标这类永远不出现。这里从客户端注册表补一份，和原版候选合并。
// 只是本地补全，不代表服务端真的允许生成；默认关，由 showHiddenEntities 开启
public final class BcdHiddenEntities {
    // 单次最多补多少条：实体注册表一般只有几百条，这个上限只为防个别整合包注册表爆炸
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
            // 只补注册表里存在、但服务端没给出来的 ID
            list.add(new Suggestion(range, text));
            added++;
        }
        return added == 0 ? original : new Suggestions(range, list);
    }

    // 当前输入位置是否在实体 ID 上：选择器里的 type=，或指令树给出的参数类型是"实体ID"
    private static boolean entityContext(String input) {
        if (input.contains("type=")) {
            return true;
        }
        try {
            if (CommandTreeHelper.currentArgumentType(input).contains("实体ID")) {
                return true;
            }
        } catch (Throwable ignored) {
            // 指令树不可用时走下面的词面兜底
        }
        // 兜底：连接早期指令树尚未就绪时，凭词面判断实体参数位（/summon，或 /execute … run summon）
        String body = input.substring(1).trim().toLowerCase(Locale.ROOT);
        return body.equals("summon") || body.startsWith("summon ")
                || body.endsWith(" run summon") || body.contains(" run summon ");
    }

    // 供 BCD 自身补全引擎使用：返回匹配当前片段的实体 ID（原版只给 path，其它模组给完整 ID）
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

    // 候选文本：与原版一致，原版命名空间只给 path，其它模组给完整 ID；
    // 已输入 namespace: 时一律给完整 ID。不匹配当前已输入片段返回 null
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
