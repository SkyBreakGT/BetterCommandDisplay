# BCD 语义检索扩展

[更好的聊天与指令](https://github.com/SkyBreakGT/BetterCommandDisplay) 的可选扩展，装上以后主模组才有下面这些能力：

- **本地语义搜索**：用一个小型中文向量模型（BGE-small-zh-v1.5）帮词库做语义匹配，搜「给我一把能挖矿的镐子」这类话也能找到 `/give` 之类；模型在本机跑，不联网。
- **AI 翻译与对话**：主模组的聊天翻译模式由这里真正调用模型，可以接 Anthropic、OpenAI 兼容接口，也可以接官方提供的聊天服务。
- **本地代理**：可选，默认关闭，只有手动打开后才在 127.0.0.1 上起一个端口。

## 怎么装

去 [Releases](https://github.com/SkyBreakGT/BetterCommandDisplay/releases) 下载 `bcd_llm_addon-1.20.1-1.0.0-all.jar`，和主模组一起放进 `mods`。这个 jar 里已经带好了运行库，不用再装别的东西。

要求：Minecraft 1.20.1 + Forge，并且装好主模组。

## 用之前要知道

- 语义搜索由主模组的搜索设置控制，第一次用会提示下载模型（约 60 MB），下完就一直在本地。
- AI 翻译要先在设置里选服务商、填地址和密钥，密钥只存在你本机。
- 如果游戏里同时装了别的带同名运行库的模组，扩展包会检测到并自动停用语义搜索，不会让游戏崩；想强制开启可以加启动参数 `-Dbcd.llm.ignoreOrtConflict=true`。

## 自己编译

这个扩展是主仓库里的子项目，编译前需要先有主模组的 jar：

```bash
# 在仓库根目录
./gradlew build

# 再进扩展目录
cd addons/bcd-llm-addon
./gradlew build
```

产物在 `build/libs/`，选 `-all.jar` 那个。

## 许可证

MIT
