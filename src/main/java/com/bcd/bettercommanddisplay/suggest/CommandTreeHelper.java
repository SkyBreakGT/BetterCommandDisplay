package com.bcd.bettercommanddisplay.suggest;

import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.SharedSuggestionProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CommandTreeHelper {
    public record Cand(String display, String fill, boolean isArgument, String typeName) {
    }

    private static final Map<String, String> ARG_TYPES = Map.ofEntries(
            Map.entry("EntityArgument", "实体选择器"),
            Map.entry("EntitySummonArgument", "实体ID"),
            Map.entry("GameProfileArgument", "玩家名"),
            Map.entry("BlockStateArgument", "方块"),
            Map.entry("BlockPosArgument", "方块坐标"),
            Map.entry("ColumnPosArgument", "平面坐标"),
            Map.entry("Vec2Argument", "二维坐标"),
            Map.entry("Vec3Argument", "三维坐标"),
            Map.entry("RotationArgument", "朝向角"),
            Map.entry("SwizzleArgument", "坐标轴组合"),
            Map.entry("ItemArgument", "物品"),
            Map.entry("ItemStackArgument", "物品"),
            Map.entry("ItemPredicateArgument", "物品判定"),
            Map.entry("ItemEnchantmentArgument", "附魔"),
            Map.entry("IntegerArgumentType", "整数"),
            Map.entry("LongArgumentType", "长整数"),
            Map.entry("FloatArgumentType", "小数"),
            Map.entry("DoubleArgumentType", "小数"),
            Map.entry("StringArgumentType", "文本"),
            Map.entry("ResourceLocationArgument", "ID"),
            Map.entry("ResourceOrTagArgument", "ID/标签"),
            Map.entry("ResourceOrTagKeyArgument", "ID/标签"),
            Map.entry("ResourceArgument", "注册ID"),
            Map.entry("ResourceKeyArgument", "注册键"),
            Map.entry("DimensionArgument", "维度"),
            Map.entry("ObjectiveArgument", "计分项"),
            Map.entry("ObjectiveCriteriaArgument", "判据"),
            Map.entry("ScoreHolderArgument", "记分持有者"),
            Map.entry("ScoreboardSlotArgument", "计分板槽位"),
            Map.entry("OperationArgument", "运算符"),
            Map.entry("TimeArgument", "时间"),
            Map.entry("MessageArgument", "消息"),
            Map.entry("ComponentArgument", "文本组件"),
            Map.entry("StyleArgument", "样式"),
            Map.entry("MobEffectArgument", "状态效果"),
            Map.entry("ColorArgument", "颜色"),
            Map.entry("TeamArgument", "队伍"),
            Map.entry("GamemodeArgument", "游戏模式"),
            Map.entry("SlotArgument", "槽位"),
            Map.entry("NbtCompoundArgument", "NBT复合"),
            Map.entry("NbtTagArgument", "NBT标签"),
            Map.entry("NbtPathArgument", "NBT路径"),
            Map.entry("ParticleArgument", "粒子"),
            Map.entry("PotionArgument", "药水"),
            Map.entry("RecipeArgument", "配方"),
            Map.entry("SoundArgument", "音效"),
            Map.entry("UUIDArgument", "UUID"),
            Map.entry("AngleArgument", "角度"),
            Map.entry("BlockPredicateArgument", "方块判定"),
            Map.entry("HeightmapArgument", "高度图"),
            Map.entry("HolderSetArgument", "注册集合"),
            Map.entry("TemplateMirrorArgument", "结构镜像"),
            Map.entry("TemplateRotationArgument", "结构旋转"),
            Map.entry("RangeArgument", "数值范围"),
            Map.entry("IdentifierArgumentType", "ID"),
            Map.entry("NbtElementArgumentType", "NBT元素"),
            Map.entry("NbtPathArgumentType", "NBT路径"),
            Map.entry("StatusEffectArgumentType", "状态效果"));

    private CommandTreeHelper() {
    }

    public static boolean available() {
        Minecraft mc = Minecraft.getInstance();
        return mc.getConnection() != null && mc.getConnection().commands != null;
    }

    public static List<Cand> nextCandidates(String input) {
        if (!available() || !input.startsWith("/")) {
            return List.of();
        }
        String body = input.substring(1);
        boolean endsWithSpace = body.endsWith(" ") || body.isEmpty();
        String[] tokens = body.split(" ", -1);
        CommandNode<SharedSuggestionProvider> node = Minecraft.getInstance().getConnection().commands.getRoot();
        // 根 children 即顶层指令 literal
        int last = tokens.length - 1;
        String partial = endsWithSpace ? "" : tokens[last].toLowerCase(Locale.ROOT);
        // 逐级下探已完成的 token；参数值 token（如 @s）无法精确匹配，走第一个参数节点继续下探
        int doneEnd = endsWithSpace ? tokens.length : last;
        for (int i = 0; i < doneEnd; i++) {
            if (tokens[i].isEmpty()) {
                continue;
            }
            CommandNode<SharedSuggestionProvider> next = null;
            for (CommandNode<SharedSuggestionProvider> c : node.getChildren()) {
                if (c instanceof LiteralCommandNode && c.getName().equalsIgnoreCase(tokens[i])) {
                    next = c;
                    break;
                }
            }
            if (next == null) {
                for (CommandNode<SharedSuggestionProvider> c : node.getChildren()) {
                    if (c instanceof ArgumentCommandNode) {
                        next = c;
                        break;
                    }
                }
            }
            if (next == null) {
                return List.of();
            }
            node = next;
        }
        List<Cand> out = new ArrayList<>();
        if (node != null) {
            for (CommandNode<SharedSuggestionProvider> c : node.getChildren()) {
                if (c instanceof LiteralCommandNode) {
                    String name = c.getName();
                    if (partial.isEmpty() || name.toLowerCase(Locale.ROOT).startsWith(partial)) {
                        out.add(new Cand("/" + name, name, false, "子指令"));
                    }
                } else if (c instanceof ArgumentCommandNode) {
                    String argName = ((ArgumentCommandNode<?, ?>) c).getName();
                    String type = typeName(c);
                    out.add(new Cand("<" + argName + ":" + type + ">", "", true, type));
                }
            }
        }
        return out;
    }

    // 当前输入位置的参数类型（如物品 / 方块 / ID）：用于判断这一格是否该走 ID 分段补全。
    // 下探逻辑与 nextCandidates 一致：参数值 token 无法精确匹配时走第一个参数节点。
    // 注意：遍历完已完成 token 后，当前正在输入的参数是 node 的下一级参数节点，
    // 必须取 node 的第一个 ArgumentCommandNode 子节点的类型，而不是 node 本身的类型——
    // 否则 /give @s d 会返回"实体选择器"（刚填完的 @s）而非"物品"（正在输入的 d），
    // 导致第二参数及以后的 ID 补全全部失效。
    public static String currentArgumentType(String input) {
        if (!available() || !input.startsWith("/")) {
            return "";
        }
        String body = input.substring(1);
        boolean endsWithSpace = body.endsWith(" ") || body.isEmpty();
        String[] tokens = body.split(" ", -1);
        int last = tokens.length - 1;
        int doneEnd = endsWithSpace ? tokens.length : last;
        CommandNode<SharedSuggestionProvider> node = Minecraft.getInstance().getConnection().commands.getRoot();
        for (int i = 0; i < doneEnd; i++) {
            if (tokens[i].isEmpty()) {
                continue;
            }
            CommandNode<SharedSuggestionProvider> next = null;
            for (CommandNode<SharedSuggestionProvider> c : node.getChildren()) {
                if (c instanceof LiteralCommandNode && c.getName().equalsIgnoreCase(tokens[i])) {
                    next = c;
                    break;
                }
            }
            if (next == null) {
                for (CommandNode<SharedSuggestionProvider> c : node.getChildren()) {
                    if (c instanceof ArgumentCommandNode) {
                        next = c;
                        break;
                    }
                }
            }
            if (next == null) {
                return "";
            }
            node = next;
        }
        // 当前正在输入的参数是 node 的下一级：取第一个参数子节点的类型。
        // 若 node 只有字面量子节点（如 /effect g），说明还在选子指令，返回空不走 ID 补全。
        if (node != null) {
            for (CommandNode<SharedSuggestionProvider> c : node.getChildren()) {
                if (c instanceof ArgumentCommandNode) {
                    return typeName(c);
                }
            }
        }
        return "";
    }

    // 树路径下最后一词不匹配任何子节点时，回退上一级列出子指令（如 /advancement a → grant/revoke）
    public static List<Cand> parentCandidates(String input) {
        int sp = input.lastIndexOf(' ');
        String parent = sp > 0 ? input.substring(0, sp) : input;
        return nextCandidates(parent + " ");
    }

    private static String typeName(CommandNode<SharedSuggestionProvider> node) {
        if (node instanceof ArgumentCommandNode) {
            ArgumentCommandNode<?, ?> arg = (ArgumentCommandNode<?, ?>) node;
            String cls = arg.getType().getClass().getSimpleName();
            String mapped = ARG_TYPES.get(cls);
            if (mapped != null) {
                return mapped;
            }
            if (cls.endsWith("Argument")) {
                return cls.substring(0, cls.length() - 8);
            }
            if (cls.endsWith("ArgumentType")) {
                return cls.substring(0, cls.length() - 12);
            }
            return cls;
        }
        return "参数";
    }
}
