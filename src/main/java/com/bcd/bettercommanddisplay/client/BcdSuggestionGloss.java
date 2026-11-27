package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 原版建议列表的中文释义：建议词替换当前输入末尾的残缺词后得到完整指令路径，
// 按该路径反查词库，有释义则把释义追加画在建议词后面
public final class BcdSuggestionGloss {
    // 释义附加宽度上限：释义再长也不把建议列表撑出屏幕
    private static final int MAX_EXTRA = 150;
    // 建议列表每帧都会逐行取释义：同一 (输入前缀, 建议词) 的组合直接复用，
    // 词库重载后整体失效；空字符串表示"查过但没有释义"
    private static final Map<String, String> CACHE = new HashMap<>();
    private static int cacheRev = -1;

    private BcdSuggestionGloss() {
    }

    // 当前输入中"建议词将要替换的位置"之前的部分：最后一个空格之前；
    // 无空格说明在根位置，指令（/t）基座是 "/"，宏（#reset）基座是空串（宏词条 key 自带 #）；
    // 普通聊天既不是指令也不是宏，不做释义。光标不在末尾的极少数场景查不到就不显示
    private static String base(String originalContents) {
        if (originalContents == null || originalContents.isEmpty()) {
            return null;
        }
        boolean command = originalContents.startsWith("/");
        if (!command && !originalContents.startsWith("#")) {
            return null;
        }
        int sp = originalContents.lastIndexOf(' ');
        if (sp < 0) {
            return command ? "/" : "";
        }
        return originalContents.substring(0, sp + 1);
    }

    public static String glossFor(String originalContents, String suggestionText) {
        String base = base(originalContents);
        if (base == null) {
            return null;
        }
        int rev = LexiconManager.version();
        if (rev != cacheRev) {
            CACHE.clear();
            cacheRev = rev;
        }
        String cacheKey = base + '\u0001' + suggestionText;
        String cached = CACHE.get(cacheKey);
        if (cached != null) {
            return cached.isEmpty() ? null : cached;
        }
        String key = (base + suggestionText).toLowerCase(Locale.ROOT);
        LexiconEntry e = LexiconManager.lookup(key);
        if (e == null && key.contains(":")) {
            // 根位置建议可能带命名空间（minecraft:tp），词库只收裸词路径
            e = LexiconManager.lookup(base + suggestionText.substring(suggestionText.indexOf(':') + 1)
                    .toLowerCase(Locale.ROOT));
        }
        // 宏词条的释义就是宏内容，本身是多行命令脚本：建议列表一行只有 12px，
        // 直接画会把多行叠出列表外，先把换行压成空格保证始终单行
        String gloss = e == null || e.value().isBlank()
                ? null
                : e.value().replace('\r', ' ').replace('\n', ' ').trim();
        // 条目数控制在可见行量级：超过就整体清空，避免输入过程中无限增长
        if (CACHE.size() > 64) {
            CACHE.clear();
        }
        CACHE.put(cacheKey, gloss == null ? "" : gloss);
        return gloss;
    }

    // 构造建议列表时计算需要额外加宽的像素：所有可见释义里最宽那条 + 间隔
    public static int extraWidth(String originalContents, List<Suggestion> list) {
        int max = 0;
        for (Suggestion s : list) {
            String g = glossFor(originalContents, s.getText());
            if (g != null) {
                max = Math.max(max, BcdFont.get().width(g));
            }
        }
        return max == 0 ? 0 : Math.min(MAX_EXTRA, max + 8);
    }
}
