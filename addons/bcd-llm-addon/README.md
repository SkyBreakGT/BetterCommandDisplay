# BCD 语义检索扩展 (bcd-llm-addon)

BetterCommandDisplay 的可选扩展包。主模组通过 SPI 接入，本扩展包负责真正落地三类 AI 能力：

- **本地语义检索**：加载 BGE-small-zh-v1.5 INT8 模型（ONNX Runtime），对本地词库做中文语义搜索与重排，全程离线、不联网（`BgeSemanticProvider` / `BgeEmbeddingProvider`）
- **LLM 翻译 / 对话**：主模组「聊天翻译」模式在这里真正调用模型，支持 Anthropic、OpenAI 兼容接口与 BCD 官方聊天接口（`LlmTranslateProvider` / `ChatRouter` / `ProviderRegistry`）
- **本地代理**：可选，只监听回环地址，配置里 `enabled=true` 才启动（`ProxyServer`）

## 依赖

- 主模组：[BetterCommandDisplay](../../README.md)（编译时依赖，运行时需同时安装）
- Minecraft 1.20.1 + Forge 47.2.0
- ONNX Runtime 1.18.x（通过 jar-in-jar 打进本扩展包，无需单独安装）

## 构建

本扩展包是主仓库里的独立 Gradle 子项目，编译时把主模组 jar 作为依赖（默认从 `../../build/libs/` 读取）。

```bash
# 1) 先在仓库根目录构建主模组
./gradlew build

# 2) 再进扩展包目录构建
cd addons/bcd-llm-addon
./gradlew build
```

产物：`build/libs/bcd_llm_addon-1.20.1-1.0.0-all.jar`（含 ONNX Runtime 的 fat jar，安装时只放这一个 jar）。

## 使用

- 装好主模组与本扩展包后，进游戏打开主模组设置 → 找到「语义检索 / LLM 翻译」相关项。
- 本地语义检索由主模组的 `smartSearch` 开关控制，模型首次使用时会自动下载 BGE 模型。
- LLM 翻译需在扩展包设置里选择服务商并配置地址 / 密钥（密钥走本地安全存储，不上传）。

## 许可证

MIT
