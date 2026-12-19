# 社区词库站 API 对接文档

> BetterCommandDisplay 模组 ↔ 社区词库站（bcd-site）的对接契约。
> 站点根地址示例：`https://bcdmc.cn`，下文用 `{SITE}` 代指。
> 词库文本文件的逐字段格式见同目录 [词库格式.md](./词库格式.md)；本文只覆盖接口契约与对接流程。

---

## 1. 对接总览

拉取与推送分为两条独立流程：

| 流程 | 角色 | 鉴权 | 用途 |
|------|------|------|------|
| **拉取** | 玩家端（模组客户端） | 无需 | 玩家端在模组启动或点击「检查更新」时拉取全部已上架词库的版本清单，对比本地版本后下载并校验完整性 |
| **推送** | 词库作者 / CI | API 密钥 | 将词库新版本的词条覆盖到站点对应词库，自动生效、不进审核 |

拉取和推送相互独立：玩家端只读公开接口，作者端用密钥写入。

---

## 2. 基础约定

- **协议**：HTTPS，请求/响应均为 JSON（文件下载除外），编码 UTF-8。
- **时间戳**：毫秒级 Unix 时间，字段如 `updatedAt` / `generatedAt`。
- **版本号**：语义化字符串，如 `1.2.0`、`1.2.0-beta`、`v2.0`。比较规则：数字段按数值比较（`1.2.10 > 1.2.9`），带 `-pre` 后缀的预发布版低于同号正式版（`1.0.0-beta < 1.0.0`），忽略 `v` 前缀和 `+build` 后缀。
- **缓存 / 条件请求**：清单、单查、下载接口均返回 `ETag` 和 `Cache-Control: private, max-age=0`。客户端轮询时带上 `If-None-Match: <上次的ETag>`；内容未变化时返回 **304 无响应体**。
- **限流**：
  - 游客：90 次/分钟（接口代价）；单 IP 单份词库下载 5 次/10 分钟，超限返回 `429` 并带 `Retry-After`。
  - 登录用户 / 带 API 密钥：400 次/分钟。
  - 304 响应、命中条件请求的下载不计下载次数。

---

## 3. 玩家端：拉取词库（推荐走清单）

### 3.1 模组配置

将模组 `BcdConfig.LEXICON_UPDATE_URL` 指向站点清单：

```
https://bcdmc.cn/api/lexicon/manifest
```

留空时模组不显示在线更新。

### 3.2 获取更新清单

```
GET {SITE}/api/lexicon/manifest
```

- 无需鉴权。
- 可带 `If-None-Match` 头 → 内容未变返回 `304`。

**响应体**

```json
{
  "ok": true,
  "generatedAt": 1797060660158,
  "count": 2,
  "lexicons": [
    {
      "id": 1,
      "modId": "bettercommanddisplay",
      "style": "",
      "name": "BetterCommandDisplay",
      "version": "0.4.0-beta9",
      "modVersion": "0.4.0-beta9",
      "gameVersion": "1.20.1",
      "count": 1770,
      "url": "https://bcdmc.cn/api/lexicons/1/download",
      "downloadZip": "https://bcdmc.cn/api/lexicons/1/download?format=zip",
      "sha256": "6533f598216ed658e6580e427807ca32c978a27ba4178c98190491984450389e",
      "etag": "\"1-1797060370360-1770\"",
      "updatedAt": 1797060370360,
      "description": "原版命令展示词库"
    }
  ]
}
```

**`lexicons[]` 字段说明**（模组 `BcdLexiconUpdater` 实际消费的是 `modId` / `version` / `url` / `sha256` / `description`，其余为扩展信息）：

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | number | 词库在站点的内部 ID |
| `modId` | string | 目标模组的 modId（与本地词库文件头 `#mod_id` 一致），空字符串表示该词库不绑定特定 mod |
| `style` | string | 风格标识；同 modId 下可有多风格词库 |
| `name` | string | 词库名称 |
| `version` | string | 词库版本（= `modVersion`），来自内容头部 `#mod_version` |
| `modVersion` | string | 同 `version`，冗余字段便于兼容 |
| `gameVersion` | string | 适配的游戏版本，如 `1.20.1` |
| `count` | number | 词条数量 |
| `url` | string | **词库 json 下载绝对地址**（sha256 对应的就是这个地址返回的字节） |
| `downloadZip` | string | zip 包下载地址（**不参与 sha256 校验**） |
| `sha256` | string | `url` 返回文件内容的 SHA-256（小写 hex），用于完整性校验 |
| `etag` | string | 该词库的资源指纹，可用于下载端点的 `If-None-Match` |
| `updatedAt` | number | 最后更新时间（毫秒） |
| `description` | string | 词库描述（可能为空串） |

### 3.3 下载词库文件

```
GET {SITE}/api/lexicons/{id}/download          # 默认 json，即清单 url 指向的内容
GET {SITE}/api/lexicons/{id}/download?format=zip
```

- 无需鉴权。
- `format` 缺省 = `json`；`json` 返回带头部声明的文本（见第 4 节），`zip` 返回打包文件。
- 可带 `If-None-Match`，命中时返回 304，不计下载次数。
- `sha256` 摘要对应的是 **json 格式**的下载字节；zip 包不提供摘要。

### 3.4 本地版本判定与校验（模组端）

1. 读取本地词库文件头 `#mod_version` 作为本地版本（文件不存在则视为空）。
2. 与清单 `lexicons[i].version` 比较：**字符串相等**即视为最新，跳过。
3. 不相等时下载 `url`，保存为该 modId 对应的源文件。
4. 若清单 `sha256` 非空，必须校验下载内容的 SHA-256；不一致则丢弃本次下载（视为失败，不覆盖本地）。

> 说明：模组端版本比较目前用字符串相等。为避免「降级」误判，站点推送端已做防降级校验（第 5.2 节），因此玩家端通常只会拿到 ≥ 本地的版本。

### 3.5 单查端点（可选，不依赖清单）

只查单个词库的版本信息，不返回词条内容：

```
GET {SITE}/api/lexicon/{id}/version
GET {SITE}/api/lexicon/version?modId={modId}&style={style}   # style 可省略
```

响应体：

```json
{
  "ok": true,
  "id": 1,
  "name": "BetterCommandDisplay",
  "modId": "bettercommanddisplay",
  "style": "",
  "version": "0.4.0-beta9",
  "modVersion": "0.4.0-beta9",
  "gameVersion": "1.20.1",
  "count": 1770,
  "updatedAt": 1797060370360,
  "sha256": "6533f598216ed658e6580e427807ca32c978a27ba4178c98190491984450389e",
  "etag": "\"1-1797060370360-1770\"",
  "download": "https://bcdmc.cn/api/lexicons/1/download",
  "downloadZip": "https://bcdmc.cn/api/lexicons/1/download?format=zip"
}
```

- 未上架 / 找不到 → `404`。
- `modId` + `style` 定位规则：`style` 省略时，若该 mod 在站上只有一个词库则自动命中；多个则需显式传 `style`。

---

## 4. 词库文件格式（下载内容）

默认 `json` 下载返回的是**带声明头的文本**：头部是 `# 键: 值` 行，空行分隔后是词条 JSON 数组。最小示例：

```text
#mod_id: bettercommanddisplay
#mod_version: 0.4.0-beta9
#mod_cname: 命令展示
#game_version: 1.20.1

[
  { "key": "tp", "value": "传送" },
  { "key": "give", "value": "给予物品" }
]
```

关键字段（站点会从头部解析并同步到词库元信息）：

| 头部键 | 说明 |
|--------|------|
| `#mod_id` | 目标模组 modId（必填，用于定位词库） |
| `#mod_version` | 词库版本号，参与版本比较与防降级 |
| `#mod_cname` | 模组中文名 |
| `#game_version` | 适配游戏版本 |
| `#author` | 作者名 |

完整字段表与词条格式规则见 [词库格式.md](./词库格式.md)。

---

## 5. 作者 / CI 端：推送更新

### 5.1 获取 API 密钥

在词库站「我的」页面生成，或调用接口（需登录态 Cookie）：

```
POST {SITE}/api/me/api-keys
Content-Type: application/json
Cookie: <登录后 Cookie>

{ "name": "ci-publish" }
```

响应（**明文密钥只在创建时返回一次，服务端只存哈希**）：

```json
{ "ok": true, "name": "ci-publish", "token": "bcd_5207e03d..." }
```

- 密钥前缀固定 `bcd_`，每用户最多 5 把。
- 列表 / 撤销：`GET {SITE}/api/me/api-keys`、`DELETE {SITE}/api/me/api-keys/{keyId}`（均需 Cookie）。
- 列表响应中密钥以脱敏形式展示（`bcd_xxxx…xxxx`），不返回明文。

### 5.2 覆盖更新词库词条

```
POST {SITE}/api/lexicon/update
Authorization: Bearer <token>        # 或 X-API-Key: <token>
Content-Type: application/json
```

**请求体**

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `lexiconId` | number | 二选一 | 直接指定词库 ID |
| `modId` | string | 二选一 | 按 modId 定位；同 mod 多风格时需配合 `style` |
| `style` | string | 否 | 风格标识；省略且该 mod 只有一个词库时自动命中 |
| `content` | string | 是 | 词库文本全文（头部声明 + 词条 JSON，见第 4 节） |
| `allowDowngrade` | boolean | 否 | 确需回退到更低版本时传 `true` |

**权限**：密钥所有者必须是该词库的作者，或为审核员 / 超管。只能改词条内容，**不能改**词库名称、分区、状态、标签。

**版本防降级**：从 `content` 头部解析 `#mod_version`，若低于词库线上版本，直接拒绝（`409`），避免把新词条覆盖回旧版。确需回退传 `allowDowngrade: true`。

**响应体**（成功）

```json
{
  "ok": true,
  "id": 1,
  "name": "BetterCommandDisplay",
  "count": 1780,
  "previousCount": 1770,
  "version": "0.4.0-beta10",
  "previousVersion": "0.4.0-beta9",
  "updatedAt": 1797060370360
}
```

推送成功后：词条被整体覆盖、`updatedAt` 刷新、密钥 `lastUsedAt` 刷新、词库作者收到站内通知，**立即生效**（不进审核）。

---

### 5.3 玩家端：词库编辑器一键投稿

模组在词库编辑器顶部提供「投稿」按钮，复用 5.1 的 API Key（`Authorization: Bearer <key>`），调用 `POST /api/lexicons`：

- 请求体：`content`（词库全文）+ `modId / style / cname / author / gameVersion / modVersion`
- 入库状态为 `pending`，审核通过才上架
- 同一 `modId + style` 已存在返回 409，后续改动用 5.2 的覆盖更新接口
- 请求体上限 8MB

模组配置项 `uploadApiKey` 为空时按钮提示「未配置 API Key」；接口地址由 `lexiconUpdateUrl` 的 origin 推导为 `/api/lexicons`，无需单独配置。

## 6. 鉴权与安全

- **密钥传递**：二选一
  - `Authorization: Bearer bcd_xxxx`
  - `X-API-Key: bcd_xxxx`（或 `X-Bcd-Key`）
- **密钥存储**：服务端只存 SHA-256 哈希，明文永不落盘；密钥管理导出也不含明文。
- **封禁**：密钥所属账号被封禁后，该密钥立即失效。
- **同源 / CORS**：站点接口为同源设计，模组端直接 HTTPS 调用不受 CORS 限制（服务端不校验 Origin）。

---

## 7. 错误码规范

所有错误响应均为 JSON，结构 `{ "error": "<可读信息>" }`，关键场景：

| 状态码 | 含义 | 典型触发 |
|--------|------|----------|
| 400 | 请求参数 / 内容格式错误 | `content` 为空或无法解析出词条 |
| 401 | 未鉴权 / 密钥无效 | 推送接口缺密钥或密钥错误 |
| 403 | 无权操作 | 密钥所有者不是词库作者也非 staff；账号被封禁 |
| 404 | 资源不存在 | 词库未找到 / 未上架；`modId`+`style` 无匹配 |
| 409 | 版本冲突 | 推送版本低于线上版本且未传 `allowDowngrade`（含 `currentVersion` / `incomingVersion`） |
| 413 | 请求体过大 | `content` 超过 8 MB |
| 429 | 限流 | 游客下载次数超限（带 `Retry-After`）或分钟代价超额 |
| 500 | 服务端内部错误 | 少见，建议带 `updatedAt` 重试 |

> 409 降级拒绝响应示例：
> ```json
> {
>   "error": "版本降级被拒绝：本次 1.1.0 低于线上 1.2.0；确需回退请传 allowDowngrade: true",
>   "currentVersion": "1.2.0",
>   "incomingVersion": "1.1.0"
> }
> ```

---

## 8. 版本与兼容策略

- 响应字段**只增不删**；新增字段不会影响已有解析。
- 破坏性变更（删除/重命名字段、改变语义）会提前通知，并在本文件「变更记录」标注。
- 模组端解析 JSON 时应忽略未知字段，以兼容未来扩展。

---

## 9. 快速开始示例

### 9.1 玩家端：拉取清单并校验（bash）

```bash
SITE=https://bcdmc.cn

# 1. 拉清单（缓存命中会 304，建议带上次 ETag）
curl -sS "$SITE/api/lexicon/manifest" -H 'If-None-Match: "上次清单ETag"' -o manifest.json -D headers.txt

# 2. 取第一个词库的 url 与 sha256
URL=$(node -e "console.log(require('./manifest.json').lexicons[0].url)")
SHA=$(node -e "console.log(require('./manifest.json').lexicons[0].sha256)")

# 3. 下载并校验
curl -sS "$URL" -o lex.json
echo "$SHA  lex.json" | sha256sum -c -
```

### 9.2 作者端：推送新版本（bash）

```bash
SITE=https://bcdmc.cn
KEY=bcd_你的密钥
# content.json 是一个 JSON 对象：{ "modId": "bettercommanddisplay", "content": "#mod_id: ...\n[...]" }
curl -sS -X POST "$SITE/api/lexicon/update" \
  -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' \
  --data-binary @content.json
```

---

## 10. 变更记录

| 日期 | 变更 |
|------|------|
| 2026-12-12 | 新增 `GET /api/lexicon/manifest`（模组端标准清单，含 `url`/`sha256` 与聚合 ETag）；新增 `GET /api/lexicon/:id/version` 与 `GET /api/lexicon/version`（轻量单查）；`/version` 响应补 `sha256`/`version` 与绝对下载地址；`POST /api/lexicon/update` 增加版本防降级校验与 `allowDowngrade`，响应补 `version`/`previousVersion`。 |
