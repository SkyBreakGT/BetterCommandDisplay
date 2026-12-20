# BCD 语义检索扩展

[更好的聊天与指令](https://github.com/SkyBreakGT/BetterCommandDisplay) 的可选扩展。安装后主模组获得以下能力：

- **本地语义搜索**：使用小型中文向量模型（BGE-small-zh-v1.5）对词库做语义匹配，搜索「给我一把能挖矿的镐子」这类描述也能命中 `/give` 等指令；模型在本机运行，不联网。
- **AI 翻译与对话**：主模组的聊天翻译模式由本扩展调用模型，可接入 Anthropic、OpenAI 兼容接口，也可接入官方提供的聊天服务。
- **本地代理**：可选，默认关闭，仅在手动开启后在 127.0.0.1 上启动端口。

## 安装

从 [Releases](https://github.com/SkyBreakGT/BetterCommandDisplay/releases) 下载 `bcd_llm_addon-1.20.1-1.0.0-all.jar`，与主模组一同放入 `mods`。该 jar 已内置运行库，无需安装其他依赖。

要求：Minecraft 1.20.1 + Forge，并已安装主模组。

## 使用前须知

- 语义搜索由主模组的搜索设置控制，首次使用会提示下载模型（约 24 MB），下载后保存在本地。
- AI 翻译需先在设置中选择服务商、填写地址与密钥，密钥仅保存在本机。
- 若游戏中同时安装了其他带有同名运行库的模组，扩展包会检测到并自动停用语义搜索，游戏不会崩溃；需要强制开启时可添加启动参数 `-Dbcd.llm.ignoreOrtConflict=true`。

## 自行编译

本扩展是主仓库中的子项目，编译前需要先有主模组的 jar：

```bash
# 在仓库根目录
./gradlew build

# 再进扩展目录
cd addons/bcd-llm-addon
./gradlew build
```

产物位于 `build/libs/`，选择 `-all.jar` 文件。

## 许可证

MIT
