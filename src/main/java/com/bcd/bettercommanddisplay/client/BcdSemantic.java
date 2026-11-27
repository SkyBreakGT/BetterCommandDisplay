package com.bcd.bettercommanddisplay.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 指令语义模板：把 "/tp A B" 这类字面指令翻成 "传送 A 到 B" 的自然中文。
// 仅覆盖高频原版指令；命中则用模板渲染，未命中回退到词库释义 + 参数原文。
// 模板里 {} 是参数占位符，按顺序填入命中路径之后的参数；多出来的参数接在末尾。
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

    // 返回 null 表示无规则，调用方回退到词库释义。
    // 每个参数是一组带颜色的分段（内容 ID 被翻译成中文、后面还可能跟着已翻译的 NBT），
    // 模板字面段用 THEME 占位，渲染时换成当前主题色——这样译文里每个词都保留它原文的颜色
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
        // 参数个数必须与模板占位符完全一致：坐标、消息这类参数是多词拼起来的，
        // 数量对不上时硬填会把 /tp @s 100 64 200 译成"传送自己到100"。
        // 这种情况退回词库释义 + 参数原文，信息至少不会错位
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

    // 把模板按 {} 拆成字面段与占位符段，保留顺序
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