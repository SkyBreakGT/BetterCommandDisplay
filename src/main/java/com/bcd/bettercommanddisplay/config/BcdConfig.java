package com.bcd.bettercommanddisplay.config;

import net.minecraftforge.common.ForgeConfigSpec;

public final class BcdConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue ENABLE_HINTS;
    // 翻译条是否在译文前显示原文指令（/tp ─ 传送到）
    public static final ForgeConfigSpec.BooleanValue BAR_SHOW_ORIGINAL;
    // 翻译条背景是否跟随原版聊天输入栏
    public static final ForgeConfigSpec.BooleanValue BAR_MATCH_INPUT;
    public static final ForgeConfigSpec.IntValue HUD_ALPHA;
    public static final ForgeConfigSpec.IntValue MAX_SUGGESTIONS;
    public static final ForgeConfigSpec.BooleanValue ESCAPE_ASTERISK;
    public static final ForgeConfigSpec.IntValue COPY_TARGET;
    public static final ForgeConfigSpec.ConfigValue<String> COLOR_VALUE;
    public static final ForgeConfigSpec.BooleanValue CLIENT_FALLBACK;
    public static final ForgeConfigSpec.BooleanValue SMART_SEARCH;
    public static final ForgeConfigSpec.BooleanValue SEARCH_CLICK_WEIGHT;
    // 搜索权重模式：0=按匹配度 1=按使用频率 2=混合（默认）
    public static final ForgeConfigSpec.IntValue SEARCH_WEIGHT_MODE;
    public static final ForgeConfigSpec.BooleanValue SUGGESTION_GLOSS;
    public static final ForgeConfigSpec.BooleanValue COPY_KEEP_FORMATTING;
    public static final ForgeConfigSpec.BooleanValue COPY_STRIP_ASTERISK;
    public static final ForgeConfigSpec.BooleanValue SPAM_COLLAPSE;
    public static final ForgeConfigSpec.BooleanValue DRAFT_PERSIST;
    public static final ForgeConfigSpec.IntValue INPUT_MAX_LENGTH;
    public static final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> LEXICON_DISABLED;
    public static final ForgeConfigSpec.BooleanValue PANEL_ANIMATION;
    public static final ForgeConfigSpec.BooleanValue BACKGROUND_IMAGE;
    public static final ForgeConfigSpec.IntValue PERF_MODE;
    // 各功能独立开关
    public static final ForgeConfigSpec.BooleanValue ENABLE_SEARCH_PANEL;
    public static final ForgeConfigSpec.BooleanValue ENABLE_ERROR_PANEL;
    public static final ForgeConfigSpec.BooleanValue LIVE_SYNTAX_CHECK;
    public static final ForgeConfigSpec.BooleanValue ENABLE_NBT_PANEL;
    public static final ForgeConfigSpec.BooleanValue DOUBLE_CLICK_EXECUTE;
    public static final ForgeConfigSpec.BooleanValue DRAG_SELECT_COPY;
    public static final ForgeConfigSpec.BooleanValue CONTEXT_MENU;
    public static final ForgeConfigSpec.BooleanValue TAB_COMPLETE;
    public static final ForgeConfigSpec.BooleanValue INPUT_LIFT;
    // 可用/不可用标记配色（独立于主题色，固定绿/红，可单独改）
    public static final ForgeConfigSpec.ConfigValue<String> AVAIL_YES_COLOR;
    public static final ForgeConfigSpec.ConfigValue<String> AVAIL_NO_COLOR;
    // 强制功能（默认关）：强制唤出聊天、强制发送（指令与聊天）绕过其它模组拦截
    public static final ForgeConfigSpec.BooleanValue FORCE_EXECUTE;
    // 强制唤出聊天时是否直接以 / 开头（命令模式）
    public static final ForgeConfigSpec.BooleanValue FORCE_CHAT_COMMAND;
    // 指令补全：把服务端指令树不提示的隐藏实体 ID 也并入建议列表
    public static final ForgeConfigSpec.BooleanValue SHOW_HIDDEN_ENTITIES;
    // 筛选器实体高亮：输入含 type= 的选择器时给匹配实体画发光轮廓（光灵箭效果）
    public static final ForgeConfigSpec.BooleanValue ENTITY_HIGHLIGHT;
    // 聊天翻译模式：0=关闭 1=仅他人·保留原文 2=仅他人·替换原文 3=仅自己·发出译文
    public static final ForgeConfigSpec.IntValue CHAT_TRANSLATE_MODE;
    // 源语言：auto=本地检测，或 zh/en/ja/ko/ru/ar…（手动指定同语言即允许中译中）
    public static final ForgeConfigSpec.ConfigValue<String> CHAT_TRANSLATE_FROM;
    // 目标语言
    public static final ForgeConfigSpec.ConfigValue<String> CHAT_TRANSLATE_TO;
    // 高密度乱码消息合并
    public static final ForgeConfigSpec.BooleanValue DENSE_MERGE;
    public static final ForgeConfigSpec.BooleanValue DENSE_SHOW_RAW;
    // 平台：0=自动 1=强制 PC 2=强制安卓（触摸操作）
    public static final ForgeConfigSpec.IntValue PLATFORM_MODE;
    // 配置界面背景
    public static final ForgeConfigSpec.IntValue CONFIG_BG_ALPHA;
    public static final ForgeConfigSpec.BooleanValue CONFIG_BG_IMAGE;
    public static final ForgeConfigSpec.ConfigValue<String> CONFIG_BG_COLOR;
    public static final ForgeConfigSpec.ConfigValue<String> CONFIG_BG_COLOR2;
    // 主题色（图形取色器写入）
    public static final ForgeConfigSpec.ConfigValue<String> THEME_COLOR;
    // 词库风格选择：每项 "mod_id=风格标签"，同名模组有多个风格词库时决定加载哪一个
    public static final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> LEXICON_STYLE;
    // 命令日志脱敏：默认只记根节点与长度，不把 /login 密码、坐标、NBT 原文写进 latest.log
    public static final ForgeConfigSpec.BooleanValue LOG_COMMAND_CONTENT;
    // 单指令跨词库映射：每项 "指令=mod_id"，让这条指令改用另一个词库里的释义
    public static final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> COMMAND_OVERRIDE;
    // 词库更新清单 URL：配置后可在词库加载页一键检查并下载新版词库；留空则不提供更新功能
    public static final ForgeConfigSpec.ConfigValue<String> LEXICON_UPDATE_URL;
    public static final ForgeConfigSpec.ConfigValue<String> UPLOAD_API_KEY;
    // 字体选择：default=原版默认字体；uniform=原版 Unicode 统一字体（中文更平滑）
    // 也可填自定义资源地址，如 "minecraft:alt" 或资源包提供的 "somenamespace:myfont"
    public static final ForgeConfigSpec.ConfigValue<String> FONT_LOCATION;
    // 渲染管线替换类模组兼容开关：检测到 Sodium/Rubidium/VulkanMod 时自动退回保守渲染
    public static final ForgeConfigSpec.BooleanValue COMPAT_RENDER_SAFE;
    // bcd-pack 离线包：启动时扫描 config/bettercommanddisplay/packs/*.zip 自动装配词库
    public static final ForgeConfigSpec.BooleanValue PACKS_ENABLED;
    // 全局 TTS 播报：调用系统语音引擎朗读高优聊天消息（默认关，纯本地不联网）
    public static final ForgeConfigSpec.BooleanValue TTS_ENABLED;
    // 语速：-10~10，0 为系统默认
    public static final ForgeConfigSpec.IntValue TTS_RATE;
    // 只播报命中关键词的消息；留空表示播报所有满足长度条件的消息
    public static final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> TTS_KEYWORDS;
    // 只播报包含自己名字（@我）的消息
    public static final ForgeConfigSpec.BooleanValue TTS_MENTION_ONLY;
    // 播报长度上限：过长的消息不朗读，避免刷屏时语音排长队
    public static final ForgeConfigSpec.IntValue TTS_MAX_LENGTH;
    // 沉浸式专注模式：Ctrl+Enter 呼出半屏多行编辑器，长指令与 NBT 分多行写完再压缩发送
    public static final ForgeConfigSpec.BooleanValue ZEN_MODE;
    // 语料检索：加载 config/bettercommanddisplay/corpus/ 下的 Wiki/说明文档并分块索引
    public static final ForgeConfigSpec.BooleanValue CORPUS_ENABLED;
    // 拓展包总开关：关掉后所有拓展包（LLM/翻译/语义搜索/第三方搜索与参数提供者）立即停止工作
    public static final ForgeConfigSpec.BooleanValue ADDONS_ENABLED;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        ENABLE_HINTS = b.comment("单行翻译条总开关：输入指令时把当前指令实时翻译成'释义 + 参数'贴在聊天输入栏上方；关闭后完全原版，搜索/报错浮动框不受影响").define("enableHints", true);
        BAR_SHOW_ORIGINAL = b.comment("翻译条显示原文：译文前显示词库匹配到的原文指令并用一条细线连接（如 /tp ─ 传送到 @s 100），关闭后只显示译文").define("barShowOriginal", true);
        BAR_MATCH_INPUT = b.comment("翻译条背景跟随聊天输入栏：开启时颜色与透明度完全和原版输入栏一致，并整行铺满、补上两条栏之间的缝隙；关闭则使用 hudAlpha 自定义黑色").define("barMatchInput", true);
        HUD_ALPHA = b.comment("翻译条自定义背景不透明度（64~255，仅在 barMatchInput 关闭时生效）").defineInRange("hudAlpha", 180, 64, 255);
        MAX_SUGGESTIONS = b.comment("Tab 补全候选上限").defineInRange("maxSuggestions", 8, 1, 16);
        ESCAPE_ASTERISK = b.comment("输入 */xxx 回车时剥离星号，作为普通聊天文本发送，不执行指令").define("escapeAsterisk", true);
        COPY_TARGET = b.comment("复制终点：0=仅粘贴至输入框 1=仅复制至系统剪贴板 2=两者同时").defineInRange("copyTarget", 2, 0, 2);
        COLOR_VALUE = b.comment("翻译条释义颜色（十六进制 RRGGBB），参数原文固定灰色").define("colorValue", "60E060");
        CLIENT_FALLBACK = b.comment("纯客户端兜底：服务器指令树没有的词库指令也推给 Tab 补全（原版服上模组指令参数位仍有提示）").define("clientFallback", true);
        SMART_SEARCH = b.comment("AI 语义搜索（本地）：中文同义词↔指令词、模糊/跳字/近似匹配、相关度排序；全部本地计算，不联网也不需要密钥").define("smartSearch", true);
        SEARCH_CLICK_WEIGHT = b.comment("点击权重：搜索栏里点得越多的词条排得越前（计数保存在 config/bettercommanddisplay/search_weights.json）").define("searchClickWeight", true);
        SEARCH_WEIGHT_MODE = b.comment("搜索排序权重模式：0=按匹配度（纯文本相关度） 1=按使用频率（点击与实际发送过的指令优先）"
                + " 2=混合（匹配度 + 使用频率，默认）。切换后立即生效，权重文件保持不变")
                .defineInRange("searchWeightMode", 2, 0, 2);
        SUGGESTION_GLOSS = b.comment("原版建议列表释义：Tab/输入弹出的原版补全列表里，指令词后面紧跟中文释义（词库未填释义不显示）").define("suggestionGloss", true);
        COPY_KEEP_FORMATTING = b.comment("复制保留 § 格式码：拖选聊天复制时把颜色/加粗等格式转成 § 代码一起复制（贴回游戏或其它客户端仍带颜色）；关闭则复制纯文本").define("copyKeepFormatting", false);
        COPY_STRIP_ASTERISK = b.comment("复制去除开头 * 号：复制以 * 开头的聊天文本/输入内容时自动剥掉前导星号").define("copyStripAsterisk", false);
        SPAM_COLLAPSE = b.comment("刷屏折叠：连续重复的聊天消息不再新增行，在原行尾追加灰色 ×N 计数；判重忽略时间戳、§ 格式符、零宽字符与私用区乱码字形").define("spamCollapse", true);
        DRAFT_PERSIST = b.comment("自动保存草稿：聊天界面意外关闭后，重新打开时恢复未发出的输入内容并置光标到末尾（成功发送的消息不会恢复）").define("draftPersist", true);
        INPUT_MAX_LENGTH = b.comment("聊天输入框字数上限（原版 256）").defineInRange("inputMaxLength", 1024, 256, 4096);
        LEXICON_DISABLED = b.comment("不参与加载的词库 mod_id 列表（设置界面'选择词库加载'里勾选，立即生效）").defineListAllowEmpty(java.util.List.of("disabledLexicons"), () -> java.util.List.of(), o -> o instanceof String);
        PANEL_ANIMATION = b.comment("浮动框过渡动画：搜索/报错浮动框打开与关闭时淡入淡出并轻微滑入").define("panelAnimation", true);
        BACKGROUND_IMAGE = b.comment("浮动框自定义背景图：把 PNG 图片放到 config/bettercommanddisplay/background.png 后开启，用作搜索/报错浮动框背景（上盖半透明黑层保证文字可读）").define("backgroundImage", false);
        PERF_MODE = b.comment("性能模式：0=自动（安卓/双核及以下/堆内存不足 1.5G 自动开启） 1=关闭 2=强制开启。开启后浮动框去掉过渡动画与背景图、缩小语义搜索候选集，不删功能").defineInRange("perfMode", 0, 0, 2);
        ENABLE_SEARCH_PANEL = b.comment("搜索浮动框总开关：关闭后聊天界面不再显示右上角搜索面板（Alt+B 也不唤出）").define("enableSearchPanel", true);
        ENABLE_ERROR_PANEL = b.comment("报错浮动框总开关：关闭后不显示报错面板，也不记录新报错").define("enableErrorPanel", true);
        LIVE_SYNTAX_CHECK = b.comment("实时语法检查：输入以 / 开头时用客户端指令树解析，语法错误实时进入报错面板").define("liveSyntaxCheck", true);
        ENABLE_NBT_PANEL = b.comment("NBT 结构面板：输入带 NBT 参数的指令时，在输入框旁列出结构树，点击标签插入").define("enableNbtPanel", true);
        DOUBLE_CLICK_EXECUTE = b.comment("双击执行指令：搜索面板/聊天记录里双击字面量指令直接发送；关闭后双击一律只填入").define("doubleClickExecute", true);
        DRAG_SELECT_COPY = b.comment("拖选复制聊天：按住鼠标拖选聊天文字后用 Ctrl+C 复制").define("dragSelectCopy", true);
        CONTEXT_MENU = b.comment("右键菜单：聊天界面右键呼出指令快捷菜单（运行/复制/编辑释义）").define("contextMenu", true);
        TAB_COMPLETE = b.comment("Tab 补全：按 Tab 用词库补全当前输入片段").define("tabComplete", true);
        INPUT_LIFT = b.comment("输入栏上移：聊天输入框整体上移一行，给翻译条腾出位置；与其它聊天类模组冲突时可关闭").define("inputLift", true);
        AVAIL_YES_COLOR = b.comment("词条'可用'标记颜色（十六进制 RRGGBB，独立于主题色，默认绿）").define("availYesColor", "40E060");
        AVAIL_NO_COLOR = b.comment("词条'不可用'标记颜色（十六进制 RRGGBB，独立于主题色，默认红）").define("availNoColor", "E04040");
        FORCE_EXECUTE = b.comment("强制发送（指令与聊天）：绕过其它模组对聊天/指令事件的取消拦截，直接向服务器发包；与服务端反作弊/权限无关，仅绕过客户端限制（默认关）").define("forceExecute", false);
        FORCE_CHAT_COMMAND = b.comment("强制唤出聊天时是否直接以 / 开头（命令模式，默认关）").define("forceChatCommand", false);
        SHOW_HIDDEN_ENTITIES = b.comment("强制显示隐藏实体：服务端指令树不提示的实体（player、marker、钓鱼竿浮标等）也从客户端注册表补进补全建议；只在本地补全，不代表服务端允许生成（默认关）").define("showHiddenEntities", false);
        ENTITY_HIGHLIGHT = b.comment("筛选器实体高亮：聊天框输入含 type= 的选择器（如 @e[type=zombie]）时，给世界里匹配的实体套用发光轮廓（光灵箭效果）；纯本机渲染，不发送任何数据").define("entityHighlight", true);
        CHAT_TRANSLATE_MODE = b.comment("聊天翻译模式：0=关闭 1=仅翻译他人消息并保留原文（追加一行译文）"
                + " 2=仅翻译他人消息且不保留原文（替换显示） 3=把要发出的聊天内容翻译后再发送。"
                + "翻译由扩展包提供，未安装可用提供者时自动不生效，不影响聊天")
                .defineInRange("chatTranslateMode", 0, 0, 3);
        CHAT_TRANSLATE_FROM = b.comment("聊天翻译源语言：auto=本地自动检测（按汉字/假名/谚文/西里尔等字符区段判断），"
                + "也可手动写 zh / en / ja / ko / ru / ar。手动指定同语言（如双语都是 zh）即为中译中，可用于润色，"
                + "连续 10 次会触发隐藏彩蛋成就")
                .define("chatTranslateFrom", "auto");
        CHAT_TRANSLATE_TO = b.comment("聊天翻译目标语言：zh / en / ja / ko / ru / ar 等两位码，默认 zh")
                .define("chatTranslateTo", "zh");
        DENSE_MERGE = b.comment("乱码消息合并：原版 §k 混淆文本（屏幕上不停滚动的随机字形）合并为一条计数；少数服务端塞的私用区/方块类异常符号也按同样方式处理").define("denseMerge", true);
        DENSE_SHOW_RAW = b.comment("乱码消息显示原文：合并后的乱码把原始内容一并显示（默认关，防止继续被刷屏）").define("denseShowRaw", false);
        PLATFORM_MODE = b.comment("平台模式：0=自动识别 1=强制 PC（键鼠） 2=强制安卓（触摸；右键改为长按，配置项改为按钮操作）").defineInRange("platformMode", 0, 0, 2);
        CONFIG_BG_ALPHA = b.comment("配置界面背景不透明度（0~255，0 为全透明）").defineInRange("configBgAlpha", 220, 0, 255);
        CONFIG_BG_IMAGE = b.comment("配置界面使用自定义背景图：取 config/bettercommanddisplay/background.png（与浮动框共用）").define("configBgImage", false);
        CONFIG_BG_COLOR = b.comment("界面背景底色（十六进制 RRGGBB），主题会选择它；同时作为浮动框背景底色").define("configBgColor", "101014");
        CONFIG_BG_COLOR2 = b.comment("界面背景底部渐变色（十六进制 RRGGBB）；留空或与底色相同则为纯色").define("configBgColor2", "");
        THEME_COLOR = b.comment("主题色（十六进制 RRGGBB），可用设置界面的调色环图形化选取").define("themeColor", "60E060");
        LEXICON_STYLE = b.comment("词库风格选择：每项 \"mod_id=风格标签\"。同一模组/原版存在多个风格词库时，只加载匹配风格的那一份")
                .defineListAllowEmpty(java.util.List.of("lexiconStyle"), () -> java.util.List.of(),
                        o -> o instanceof String);
        LOG_COMMAND_CONTENT = b.comment("日志记录完整指令：默认关。latest.log 里的指令只记录根节点与长度，"
                + "/login 密码、私密坐标、超长 NBT 不会原样落盘；排查问题时打开可记录完整原文")
                .define("logCommandContent", false);
        COMMAND_OVERRIDE = b.comment("单指令跨词库映射：每项 \"指令=mod_id\"，让这条指令改用另一个词库里的释义（指令写完整路径，如 /tp）")
                .defineListAllowEmpty(java.util.List.of("commandOverride"), () -> java.util.List.of(),
                        o -> o instanceof String);
        LEXICON_UPDATE_URL = b.comment("词库更新清单 URL：默认指向社区词库站，玩家点「检查更新」才联网；留空则隐藏该按钮。"
                + "接口契约见 docs/词库站API对接.md。"
                + "清单格式：{\"lexicons\":[{\"modId\":\"minecraft\",\"style\":\"\",\"version\":\"1.20.1-3\","
                + "\"url\":\"https://.../minecraft.json\",\"sha256\":\"可选\",\"description\":\"可选\"}]}")
                .define("lexiconUpdateUrl", "https://bcdmc.cn/api/lexicon/manifest");
        UPLOAD_API_KEY = b.comment("词库站 API Key：在站点个人中心生成后填入，词库编辑器的「投稿」按钮用它上传；留空则不可投稿")
                .define("uploadApiKey", "");
        FONT_LOCATION = b.comment("字体选择：default=原版默认；也可填任意已加载的字体资源地址 namespace:path"
                + "（由字体资源包提供，例如「平滑字体」包里的 smoothfont:font）。"
                + "设置界面里的字体按钮会在所有已加载字体间循环切换。"
                + "装了 Modern UI 时文字渲染由它统一接管，本项自动失效。"
                + "留空或填 default 时使用原版默认字体，保持原行为不变")
                .define("fontLocation", "default");
        COMPAT_RENDER_SAFE = b.comment("渲染兼容模式：检测到 Embeddium/Oculus（1.20.1 的钠与鸢尾花）、Rubidium、"
                + "VulkanMod、Optifine 等替换渲染管线的模组时，自动关闭可能冲突的自定义背景图与过渡动画，"
                + "退回纯 GuiGraphics 基本绘制。关闭后强制使用 BCD 自定义渲染（可能与渲染优化模组冲突）")
                .define("compatRenderSafe", true);
        PACKS_ENABLED = b.comment("bcd-pack 离线包：把词库 zip 放进 config/bettercommanddisplay/packs/ 后自动装配，"
                + "整合包作者可以「解压即用」。包内词库头部支持 #require-version 与 #disable-plugins 声明")
                .define("packsEnabled", true);
        TTS_ENABLED = b.comment("语音播报：用系统语音引擎朗读高优聊天消息（Windows 走 SAPI，其它平台静默跳过）。"
                + "纯本地调用，不联网、不发送任何数据")
                .define("ttsEnabled", false);
        TTS_RATE = b.comment("语音播报语速（-10~10，0 为系统默认）").defineInRange("ttsRate", 0, -10, 10);
        TTS_KEYWORDS = b.comment("语音播报关键词：消息包含任一关键词才朗读（大小写不敏感）；留空则播报所有满足条件的消息")
                .defineListAllowEmpty(java.util.List.of("ttsKeywords"), () -> java.util.List.of(),
                        o -> o instanceof String);
        TTS_MENTION_ONLY = b.comment("只播报提到自己的消息：消息里出现你的玩家名时才朗读")
                .define("ttsMentionOnly", false);
        TTS_MAX_LENGTH = b.comment("语音播报长度上限（字符数）：超过不朗读，避免长文排队堵塞")
                .defineInRange("ttsMaxLength", 120, 10, 1000);
        ZEN_MODE = b.comment("沉浸式专注模式：在聊天输入框按 Ctrl+Enter 呼出半屏多行编辑器，"
                + "长指令与 NBT 可以分多行书写并折叠查看结构，提交时自动压缩回单行发送")
                .define("zenMode", true);
        CORPUS_ENABLED = b.comment("语料检索：把 Wiki / 说明文档（.md / .txt / .json）放进 "
                + "config/bettercommanddisplay/corpus/ 后自动分块建索引，支持按语义关键词检索原文。"
                + "纯本地读取，不联网")
                .define("corpusEnabled", true);
        ADDONS_ENABLED = b.comment("拓展包总开关：关闭后所有拓展包功能（AI 翻译、语义检索、第三方搜索与参数提供者）"
                + "立即停止被调用，不再产生任何网络请求或模型推理；主模组本地词库功能不受影响")
                .define("addonsEnabled", true);
        SPEC = b.build();
    }

    private BcdConfig() {
    }
}
