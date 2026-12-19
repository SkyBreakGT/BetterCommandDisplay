package com.bcd.bettercommanddisplay.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class BcdSemantic {

    private static final Map<String, String> RULES = Map.ofEntries(
            Map.entry("/tp", "传送 {} 到 {}"),
            Map.entry("/teleport", "传送 {} 到 {}"),
            Map.entry("/give", "给予 {} {} {}"),
            Map.entry("/effect give", "给予 {} {} 效果 {} 秒 {} 级"),
            Map.entry("/effect clear", "清除 {} 的 {} 效果"),
            Map.entry("/kill", "击杀 {}"),
            Map.entry("/gamemode", "切换游戏模式为 {}"),
            Map.entry("/defaultgamemode", "设置默认游戏模式为 {}"),
            Map.entry("/time set", "设置时间为 {}"),
            Map.entry("/time add", "时间增加 {}"),
            Map.entry("/weather", "设置天气为 {}"),
            Map.entry("/weather clear", "设置天气为晴朗"),
            Map.entry("/weather rain", "设置天气为下雨"),
            Map.entry("/weather thunder", "设置天气为雷暴"),
            Map.entry("/summon", "召唤 {} 于 {}"),
            Map.entry("/setblock", "在 {} 放置 {}"),
            Map.entry("/fill", "填充 {} 到 {} 为 {}"),
            Map.entry("/tell", "对 {} 说：{}"),
            Map.entry("/msg", "对 {} 说：{}"),
            Map.entry("/w", "对 {} 说：{}"),
            Map.entry("/say", "说：{}"),
            Map.entry("/me", "* {}"),
            Map.entry("/clear", "清除 {} 的物品 {}"),
            Map.entry("/enchant", "为 {} 附魔 {} {} 级"),
            Map.entry("/xp add", "给予 {} {} 经验"),
            Map.entry("/xp set", "设置 {} 的经验为 {}"),
            Map.entry("/xp query", "查询 {} 的经验"),
            Map.entry("/difficulty", "设置难度为 {}"),
            Map.entry("/gamerule", "设置规则 {} 为 {}"),
            Map.entry("/seed", "查看世界种子"),
            Map.entry("/locate", "定位 {}"),
            Map.entry("/locatebiome", "定位生物群系 {}"),
            Map.entry("/playsound", "播放声音 {} 给 {}"),
            Map.entry("/stopsound", "停止 {} 的声音 {}"),
            Map.entry("/title", "向 {} 显示标题 {}"),
            Map.entry("/scoreboard objectives add", "添加计分板目标 {}"),
            Map.entry("/scoreboard objectives remove", "移除计分板目标 {}"),
            Map.entry("/scoreboard players set", "设置 {} 的 {} 分数为 {}"),
            Map.entry("/scoreboard players add", "给 {} 的 {} 分数加 {}"),
            Map.entry("/scoreboard players reset", "重置 {} 的 {} 分数"),
            Map.entry("/tag add", "给 {} 添加标签 {}"),
            Map.entry("/tag remove", "移除 {} 的标签 {}"),
            Map.entry("/execute", "执行 {}"),
            Map.entry("/function", "运行函数 {}"),
            Map.entry("/ride", "让 {} 骑乘 {}"),
            Map.entry("/ride mount", "让 {} 骑乘 {}"),
            Map.entry("/ride dismount", "让 {} 下骑"),
            Map.entry("/damage", "对 {} 造成 {} 点伤害"),
            Map.entry("/attribute", "修改 {} 的 {} 为 {}")
    );

    private BcdSemantic() {
    }

    public static List<BcdBarText.Seg> render(String key, List<List<BcdBarText.Seg>> params) {
        String tpl = RULES.get(key.toLowerCase(Locale.ROOT));
        if (tpl == null) {
            return null;
        }
        List<String> parts = splitTemplate(tpl);
        int slots = 0;
        for (String part : parts) {
            if ("{}".equals(part)) {
                slots++;
            }
        }
        if (params.size() != slots) {
            return null;
        }
        List<BcdBarText.Seg> out = new ArrayList<>();
        int pi = 0;
        for (String part : parts) {
            if ("{}".equals(part)) {
                out.addAll(params.get(pi++));
            } else {
                out.add(new BcdBarText.Seg(part, BcdBarText.THEME));
            }
        }
        return out;
    }

    private static List<String> splitTemplate(String tpl) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < tpl.length()) {
            int j = tpl.indexOf("{}", i);
            if (j < 0) {
                out.add(tpl.substring(i));
                break;
            }
            if (j > i) {
                out.add(tpl.substring(i, j));
            }
            out.add("{}");
            i = j + 2;
        }
        return out;
    }
}
