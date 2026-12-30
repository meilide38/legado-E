# HANDOFF.md — legado-E 长期项目交接文档

> **接手 AI 必读**：先读本文档，再核对实际代码与 GitHub 状态。文档与代码 / GitHub 冲突时，**以实际代码和最新 GitHub 状态为准，并顺手修正本文档**。
> 每次完成任务后，必须同步更新本文档（新需求、已做修改、提交号、验证状态、未解决问题、下一步），并随任务一起提交。不要把 GitHub 凭证、API Key、密码写进本文档或代码。

---

## 0. 快速接手清单

1. `git fetch origin && git log --oneline -10`（或查 GitHub API）确认最新提交、PR、Release。
2. 对照本文第 3 节的实现位置读代码，不要凭记忆改。
3. 技术选型自行判断，**不要反复把技术细节抛回给用户**；用户明确关心的是结果和交互。
4. 完成后更新本文档并提交；**未经明确要求不要触发 Release、不要反复构建 APK**。
5. 若涉及签名、密钥、WebDAV 凭据，只使用 GitHub Actions Secrets 或用户临时提供的环境变量，禁止落库。

---

## 1. 项目用途、技术栈与主要功能

- **项目**：`meilide38/legado-E`，基于 Legado / 阅读 Sigma 的 Android 阅读器分支，中文界面为主。
- **技术栈**：Kotlin + Java；Gradle 8.14.4（wrapper）、JDK 17、`compileSdk 36`、AndroidX、Room + KSP、协程、原生 View 布局；`modules/book`、`modules/rhino`、`modules/web`（pnpm 构建 Web 资源，Release 工作流会构建）。
- **主要功能模块**：
  - 阅读器主体（书源、书架、阅读界面等，继承自上游 Legado）。
  - **CountAway / 倒数日**：事件增删改、主页列表、日历、提醒、桌面小组件、WebDAV 同步、手动备份导入导出。
  - **生日 / 人生计时**：出生日期时间记录、年龄与存活时长实时计算、生日当天庆祝页、隐藏的人生反思页（73.48 年参考值与语录）。
- **包名**：debug 为 `io.legado.app.debug`，正式 Release 为 `io.legado.app.release`（可覆盖安装旧正式版，签名必须一致）。

---

## 2. 当前基线（交接时间：2026-12-22 04:20 GMT+8）

| 项目 | 状态 |
| --- | --- |
| 主分支 | `main` |
| 当前最新代码 | `f4d09869294833d926fd4ebf241626f56bd9d453` — `Allow countdown event titles up to 500 KiB (#22)`（PR #22，已合并） |
| PR #19 | `3802440a8aa8c6ef9d75953898d34336193f7a84` — 倒数日界面与备份相关改造；**该 PR 同时移除了此前生日/人生反思页面及入口**，不可再按旧记录认定这些页面当前可用 |
| PR #20 | `3f570f8f8db9168943d78ba63655584a6fe04b0c` — 补齐倒数日强调文字颜色资源 |
| PR #21 | `cb3d0ff8d1e94a976bf03c19f50903861e80b8eb` — 补齐 `CountdownMarkdownCodec` import |
| PR #22 | `f4d09869294833d926fd4ebf241626f56bd9d453` — 倒数日标题上限提高到 500 KiB（按 UTF-8 字节计算） |
| 最新 Release | `3.202612231703`（Run `51293120557` / #81 成功；APK：`legado_3.202612231703.apk`） |
| 最近两次失败运行 | Run `51310870122` / #82、`51311396631` / #83；均因当前提交已发布过而被重复发布保护拦截，**不是 APK 编译失败** |
| 版本号格式 | `3.YYYYMMDDHHmm`（中国时间）；`versionCode = 1_000_000_000 + 自 2000-01-01 起的分钟数` |
| 工作流 | 仅 `.github/workflows/signed-release.yml` 一个，名称 `Release APK`，手动 `workflow_dispatch`，仅允许从 `main` 触发；临时验证工作流已删除 |

> 版本与 Tag 严格校验：必须高于最新 Tag、versionCode 递增、Tag/Release/APK 文件名/包名/签名一致；同一提交已打 Tag 会拒绝再次发布。

---

## 3. 已完成功能及实现位置

| 功能 | 实现位置 | 关键说明 |
| --- | --- | --- |
| 倒数日 Markdown 手动备份 | `app/src/main/java/io/legado/app/countdown/data/CountdownMarkdownCodec.kt`、`data/BackupFlow.kt`、`data/CountdownStorageCodec.kt`、`ui/MainActivity.kt` | 手动导出/导入使用 `.md`；Markdown 概览表格 + ` ```countaway-json ` 代码块承载完整 JSON，保证无损往返；兼容旧 JSON 导入。**WebDAV 与内部存储仍为 JSON，不要改成 Markdown。** |
| 倒数日 WebDAV 近实时同步 | `data/CountdownSync.kt`、`webdav/WebDavBackupScheduler.kt`、`webdav/WebDavBackupEngine.kt`、`ui/MainActivity.kt` | 前台轮询约 500ms（PR #12/#13/#15）；`CountdownMerge.kt` 按 `updatedAt` 合并生日与事件，删除用 tombstone。 |
| 生日 / 人生计时（历史实现） | `data/BirthdayAge.kt`、`data/CountdownSnapshot.kt`、`data/CountdownRepository.kt`、`data/CountdownStorageCodec.kt`、`data/CountdownMerge.kt` | 生日数据模型及部分存储/同步逻辑曾由 PR #17/#18 引入；但 PR #19 移除了生日/人生反思页面及入口。**当前不要向用户声称生日主页、庆祝页或反思页仍可访问**；如需恢复，先核对 `main` 实际代码并作为新需求处理。 |
| 本次改造：生日主页重排 | `ui/BirthdayActivity.kt`（提交 `780e0e23`） | 主卡片直接显示出生年月日、出生时:分:秒；下方实时显示“已来到世界 X 岁 X 月 X 天 + 时分秒 + 总天数”；新增“长按编辑出生信息”入口；长按展开内联编辑器（日期/时间/秒数/取消/保存），保存后写回仓库并触发 WebDav 同步；反思页保留并新增“返回”。 |
| APK 发布 | `.github/workflows/signed-release.yml` | 单一工作流；详见第 7 节。 |

---

## 4. 用户明确提出的设计要求与交互偏好

1. 倒数日手动导出/导入必须是 **`.md`**，且无损往返、兼容旧 JSON；WebDAV 与内部 JSON 不动。
2. 生日主页要求：
   - 主页面直接显示**出生年月日**；
   - 下一行显示**出生时、分、秒**；
   - 时分秒（存活计时）**实时更新**；
   - 再下一行设置**「长按编辑出生信息」**入口；
   - 长按后可修改出生**年月日时分秒**，保存后重新打开仍有效。
3. 之前已合并的生日功能、**73.48 年参考值及相关语录不要未经分析就删除**，要整合进新主页流程。
4. 技术细节由 AI 自行判断，**不要反复让用户选弹窗 / 页面 / 方案**。
5. 不要擅自触发正式 Release；不要反复构建 APK；完成后更新交接文档。
6. 中文界面文案需同时维护 `values/countdown_strings.xml` 与 `values-zh-rCN/countdown_strings.xml`。
7. 隐私：不要把生日、手机号、密钥等个人信息写进公开文档或代码；GitHub 凭证只用临时环境变量。

---

## 5. 验证状态

- **已完成（GitHub Actions，用户本次授权）**：
  - 临时验证工作流运行 `:app:testAppDebugUnitTest :app:assembleAppDebug`，最终 Run `50889511935` 成功（`BUILD SUCCESSFUL in 2m 58s`）。
  - 单元测试 **19 个全部通过**：`ExampleUnitTest` 1、`JsTest` 7、`BirthdayAgeTest` 4、`CountdownMergeTest` 7，0 失败。
  - Debug APK 构建成功：`legado_3.202612220416.apk`，SHA-256 `5045ea0cc561f05a51d866165dfe8e151a48d3eea19e8c10ed896810bad16d77`，作为 Actions artifact `app-debug-apk` 保存（未发布）。
  - Web 资源构建、JDK 17、Gradle、Android SDK 36 / build-tools 36.0.0 安装均通过。
- **验证中发现并修复的问题**：
  - PR #18 把 `Result<BirthdayProfile?>` 的 lambda 参数误当作 `CountdownSnapshot`，导致 `:app:compileAppDebugKotlin` 报 `Unresolved reference 'birthday'`；已由 `233754847` 修正为 `profile?.birthAt`。
  - `BirthdayAgeTest.birthdaySnapshotRoundTripsAndKeepsSchemaNineReadable` 在 JVM 单测中因 `org.json` 使用 android.jar 桩抛出 `RuntimeException`；已由 `659fc906c` 添加 `testImplementation("org.json:json:20240303")` 修复。
- **仍未验证**：真机长按/编辑/保存/重启持久化、生日当天入口共存、反思页返回、每秒刷新；PR #17 的正式版真机手感也未确认。
- 此前 Markdown 备份编解码用 Python 复刻做过 6 类用例验证（正常/空/异常/中文特殊字符换行/范介字符/旧 JSON），但那是离线验证，不是 Android 端自动化测试。

---

## 6. 当前未完成任务与下一步计划

1. **真机验证**：Actions 单测与 Debug 构建已通过；下一步由用户在真机安装 Debug APK，按第 5 节“仍未验证”清单逐项确认。
2. 若用户明确要求发布：手动触发 `.github/workflows/signed-release.yml`（从 `main`，环境 `release`），发布新版本；**不要自动触发**。Debug APK 仅作为 Actions artifact，不是发布产物。
3. 如发现生日当天隐藏编辑入口回归，优先修 `BirthdayActivity.render()` 中 `editPanel.visibility` 逻辑，保持长按入口始终可用。
4. 考虑给生日主页格式化/时间计算补 JVM 单元测试，减少纯真机验证成本。
5. 下一位 AI 开始新任务时：先读本文档 → 查 GitHub 最新状态 → 对照代码 → 实施 → 更新本文档并提交。

---

## 7. 构建、签名、APK 安装与 Release 发布规则

- **日常提交 / PR 不构建**：唯一工作流只从 `main` 手动触发。
- **触发前检查**：当前提交是否已打 Tag（已打则拒绝重复发布）；版本号必须高于最新 Tag 且格式 `3.YYYYMMDDHHmm`（中国时间）。
- **构建命令（工作流内）**：`./gradlew :app:assembleAppRelease -PappVersion=$VERSION -PRELEASE_STORE_FILE=legado-e.jks -PRELEASE_KEY_ALIAS=... -PRELEASE_STORE_PASSWORD=... -PRELEASE_KEY_PASSWORD=...`
- **签名**：密钥来自 GitHub Secrets `KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_PASSWORD` / `KEY_ALIAS`；仓库内 `signing/` 等私钥绝不提交。基线证书 SHA-256：`0193065916df2d235d27f312075d113b9fcc54df4441a73e4d65143687b5cd96`（工作流变量 `BASELINE_CERT_SHA256`），校验不一致会失败。
- **产物校验**：包名 `io.legado.app.release`、versionName/versionCode、APK 文件名 `legado_<VERSION>.apk`、`zipalign -c -v 4`、签名证书、Tag/Release/资产一致性全部通过后才会发布。
- **安装**：正式版可覆盖安装旧正式版（同包名同签名）；debug 包为 `io.legado.app.debug`，与正式版共存。
- **禁止事项**：新增第二个 workflow 文件（会让工作流的“单工作流检查”失败）；绕过版本号校验；复用已发布 Tag；把密钥/令牌写进仓库。

---

## 8. 已知问题、风险与不能擅自修改的内容

- **单工作流约束**：`.github/workflows/signed-release.yml` 是唯一允许的 workflow；不要为了自动化交接新建 Actions 文件。
- **生日时间限制**：`BirthdayAge.between` 拒绝未来出生时间，保存时会校验 `<= now`；设备时间被回拨可能导致计时显示异常，不要删掉校验来“修”显示。
- **生日判断粒度**：`MainActivity.maybeOpenBirthdayScreen()` 只按“月-日”判断，每天自动打开一次；不要改成精确到时分秒的重复弹窗。
- **Markdown 备份**：`countaway-json` 代码块是数据载体，概览表格只是给人看的；不要手写概览表当成数据源，也不要把 WebDAV  payload 改成 Markdown。
- **数据版本**：当前存储 schema 为 `10`（`CountdownStorageCodec.CURRENT_VERSION = SYNC_VERSION`），兼容 `1..10`；改动字段需同步更新编解码、合并、测试。
- **字符串双份**：新增/修改界面文案必须同时改英文与中文资源，否则中文界面会回退英文。
- **隐私**：不要把用户生日、手机号、API Key、PAT 写进 `HANDOFF.md` 或源码注释；历史对话里的令牌不要复用/留存。
- **跨仓内容**：个人网站 `meilide38/dabao`（简历 / 倒数日 / 项目档案页）与 `telegram-export` 的迁移属于另一个仓库，不在本仓库范围内；不要在本仓库寻找那些页面。

---

## 9. 自动化交接：能做到什么，做不到什么

- **做不到**：GitHub Actions 无法读取用户在 ChatGPT、其他 AI 或本地聊天里说过的话；跨 AI 对话不会自动同步到仓库。不要假装能自动读取。
- **当前可靠机制**：由**当前 AI 在任务结束时**把确认过的需求、改动、验证状态写进 `HANDOFF.md`，并随任务代码一起提交 —— 这是唯一可靠的同步入口。
- **可选增强（未实施）**：在 PR 模板里加一条勾选“已更新 HANDOFF.md”，或在现有唯一工作流里加一个“检查文档是否随 PR 改动”的步骤；但工作流是 Release 专用且只能从 `main` 手动触发，**不要为了自动化增加复杂度或新建 workflow**。
- **边界**：自动化只能围绕仓库事件（commit / PR / tag）工作；用户需求必须有人写进文档后才成为仓库事实。

---

## 10. 最近一次交接记录

| 时间（GMT+8） | 事项 | 对应提交 / PR | 验证状态 | 下一位 AI 从哪里继续 |
| --- | --- | --- | --- | --- |
| 2026-12-21 19:26 | 生日 / 人生计时基础功能合并 | `dc3e1665a` / PR #17 | 已构建发布 Release `3.202612220329`；真机手感未确认 | 保持 73.48 年/quotes，不重复造轮子 |
| 2026-12-22 04:00 | 建立长期 `HANDOFF.md`；生日主页改为直接显示出生日期/时间、实时计时、长按编辑并持久化 | 功能提交 `780e0e23`；文档提交 `feb02918` | 静态检查通过；当时未编译、未真机验证 | 先按第 5 节验证；需要发布时再由用户明确授权触发工作流 |
| 2026-12-22 04:04 | 代码审查修复出生档案加载期间误覆盖风险 | PR #18，合并提交 `35d0b2bf` | 独立 Kotlin/JVM smoke test 通过；当时未跑 Gradle | 先完成项目单元测试与 Debug 构建，再真机验证 |
| 2026-12-22 04:20 | GitHub Actions 验证、修复编译与 JVM 单测问题、单测与 Debug 构建全部通过 | 修复提交 `233754847`、`659fc906c`；临时验证工作流 `c8320de74`（已删除） | Run `50889511935` 成功：19 个单测通过，Debug APK `legado_3.202612220416.apk` 构建成功 | 真机验证；需要发布时再由用户明确授权触发正式工作流 |

---

## 11. 每次任务的交接规则（强制）

1. **开始**：读本文档 → 查代码/GitHub 实际状态 → 冲突以实际为准并修正文档。
2. **过程**：技术细节自行决定；不要把方案选择反复抛给用户；不要擅自触发 Release。
3. **结束**：在本文档追加/更新：新需求、已完成修改、提交与 PR、验证/未验证项、未解决问题、下一步。
4. **提交**：文档与代码同批或紧接着提交推送；最后向用户说明文档位置、记录了什么、自动同步的边界。


## 12. 2026-12-22 验证与工作流恢复记录

- 用户明确授权本次使用 GitHub Actions 做验证，但禁止正式 Release、发布 APK、修改签名配置和其他功能改造。
- 为运行单元测试和 Debug 构建，曾临时添加 `.github/workflows/verify-build.yml`（仅 `workflow_dispatch`），先后运行 Run `50887850886`、`50888697494`（失败并修复）、`50889511935`（成功）。
- 最终 Run `50889511935`：19 个 JVM 单元测试全部通过，`:app:assembleAppDebug` 成功，Debug APK 作为 Actions artifact `app-debug-apk` 保存，**未发布**。
- 验证工作流已从仓库删除；`.github/workflows/` 目录最终只剩 `.github/workflows/signed-release.yml`（`Release APK`，手动 `workflow_dispatch`）。
- 全程未触发正式 Release、未发布 APK、未修改签名配置、未做其他功能改造。


## 14. 2026-12-22 Release 失败修复

- 失败运行：Run `50889458677`，触发提交 `4703a98d31e4671c09300ef420d5282f9c01020b`。APK 编译、签名、包名/版本号/证书/zipalign 检查均成功；最终来源保护因 `main` 在构建期间前进而失败，Release 未发布。
- 根因：最终检查要求远程 `main` 的 HEAD 必须与触发时固定的 `GITHUB_SHA` 完全相等。只要构建期间有新提交进入 `main`（即使只是后续修复或文档提交），就会错误地阻止发布。
- 修复：提交 `a74ca72a0598028263e29ad1f2660ca0e225d506` 修改唯一工作流 `.github/workflows/signed-release.yml`。最终检查改为验证触发时的 `GITHUB_SHA` 仍是当前 `main` 历史中的祖先：允许 `main` 正常向前推进；若触发提交因强制推送等原因已不属于当前 `main` 历史，仍拒绝发布。
- 安全边界：构建仍使用触发时固定的提交 SHA，不会悄悄切换到构建期间的新代码；Tag/Release 重复检查、版本校验、签名校验、单 APK 限制均保留。
- 当前状态：代码已提交到 `main`；尚未运行新的 Actions 验证，尚未触发正式 Release。不得把本次代码修改描述为已通过构建或已发布。
- 下一步：在用户明确授权后，单独运行正式 Release 工作流验证修复；在此之前不触发发布。

## 15. 2026-12-22 Release 工作流提速与精简

- 用户要求：删除发布工作流中多余的前置动作，减少等待，并把改动写入交接文档。
- 已修改唯一工作流 `.github/workflows/signed-release.yml`，提交 `674aa43e87a084d41728efe7db86e7ea5c5f9c5b`。
- 优化内容：
  1. 将版本号格式、日期有效性、versionCode 递增、已发布 Tag 等检查提前到 Node/pnpm/Web 资源准备之前。无效版本会更早失败，不再先等待 Web 资源构建。
  2. 合并最终来源保护中的 Git 远程获取：原先分别执行 `git fetch --tags origin` 与 `git fetch origin main --tags`，现在只执行一次 `git fetch origin main --tags`，再完成已发布提交检查和祖先关系检查。
- 保留必要流程：唯一工作流策略、Node/pnpm 构建 APK 内嵌 Web 资源、JDK/Gradle、缺失 Android SDK 组件安装、正式签名、单 APK 构建、包名/版本/证书/zipalign 校验、重复发布保护、Release 上传与发布后校验、失败时安全回滚。
- 未删除 SDK 缺失组件安装、Web 资源构建或发布后校验：这些步骤分别保障构建依赖、APK 内容完整和实际发布资产正确；盲目删除可能导致构建失败或错误交付，且它们不是单纯重复动作。
- 验证状态：已核对修改后的工作流文本与步骤顺序；**尚未运行 Actions，也未触发正式 Release**，因此没有声称构建耗时已实测下降。
- 下一步：下次用户手动启动 Release 时，观察版本检查是否在耗时准备步骤前完成；如仍有明显耗时，再依据 Actions 日志定位真正瓶颈，避免凭感觉删掉必要依赖。

## 16. 2026-12-22 用户授权启动正式 Release（当前受工具能力限制）

- 用户明确授权：本次由 AI 代为启动一次正式 Release，不需要用户手动操作；目标是发布正式签名 APK 并交付安装包。
- 启动前已确认唯一工作流为 `.github/workflows/signed-release.yml`，触发方式为 `workflow_dispatch`，仅允许从 `main` 运行；最近工作流精简提交为 `674aa43e87a084d41728efe7db86e7ea5c5f9c5b`，本次交接记录提交为 `5eee678cc7e355c1786b0c72e2eb683e26176889`。
- **当前未能启动**：本次可用 GitHub 连接器只提供工作流/运行记录读取、文件更新及失败任务重跑等操作；没有创建 `workflow_dispatch` 运行的写入接口。通用 `fetch` 明确仅支持 GET，不能用于 POST 启动工作流。没有调用不受支持的接口，也没有假称已开始构建。
- 状态：本次没有产生新的 Actions Run ID，没有构建 APK，也没有创建 Release。用户已授权发布，不需要再次征求发布许可；后续只需获得可用的 GitHub Actions workflow dispatch 能力即可启动。
- 下一步：启用/提供支持 GitHub Actions `workflow_dispatch` 的连接器操作后，直接从 `main` 启动本工作流（版本输入留空，按工作流规则自动生成），跟踪运行至结束，验证 GitHub Release 与 APK 资产，并向用户交付安装包。不要创建第二个 workflow，也不要重复构建。


## 17. 2026-12-24 外部 UI 设计参考资源：Stringers

用户提供并希望纳入项目长期交接的设计资源。它作为**设计参考库**使用，不代表本项目已经安装 Skill、引入依赖或采用其中任何一套品牌风格。

### 17.1 资源入口

- 品牌设计画廊：<https://stringers.io/brands/>
- GitHub 仓库：<https://github.com/komako-workshop/stringers>
- 项目介绍文章：<https://blog.bnoai.com/docs/get-money/ai/ai-agent/stringers-indie-app-full-process-skill>
- 用户提供的 Skill 安装命令：
  `npx skills add komako-workshop/stringers`

### 17.2 用户提供的资源规模说明

据用户提供的项目介绍，资源包括：

| 资源 | 参考用途 |
| --- | --- |
| 300+ 品牌设计规范 | 研究品牌配色、字体、排版、组件和整体视觉语言 |
| 301 套原创 UI 风格 | App 页面布局与视觉方向参考 |
| 100 套原生动效 | 交互反馈、过渡和动效参考 |
| 166 套付费墙 | 商业化界面结构参考 |
| 1000 款商店页 | 应用商店展示与 ASO 参考 |
| 814 条广告视频拆解 | 广告创意和产品表达参考 |

**核验边界：** 上述数量来自用户提供的介绍材料，本次写入交接文档时未逐项核验仓库内容、数量或 Skill 当前安装兼容性。后续 AI 如需引用具体数量或使用某个资源，应先检查仓库当前内容与对应文件，不要把这些数字当作永久不变的事实。

### 17.3 在 legado-E 中的使用方式

1. **先明确页面任务**：先说明页面服务什么功能、主要信息层级和用户操作，再选择参考品牌；不要只因某个品牌好看就整页照搬。
2. **提取设计语言**：从参考中提取颜色系统（主色/背景/文字/状态色）、字体与字号层级、间距、圆角、边框、阴影、图标、组件结构及交互状态，必要时整理为项目自己的 `DESIGN.md`。
3. **转译为 Android 原生规范**：把参考转换成项目现有 Android 主题、颜色资源、Typography、尺寸/间距、Shape 和原生组件状态；不要把网页 CSS、SwiftUI 或 Expo 代码直接照搬进 Kotlin/View 项目。
4. **优先复用现有架构**：先检查现有主题资源、颜色资源、字符串资源和页面组件；避免为单个页面额外引入庞大 UI 框架或重复造组件。
5. **保持功能正确**：视觉改造不能破坏现有阅读、倒数日、备份、WebDAV、无障碍、深浅色主题和数据兼容行为。视觉参考与功能实现分开审查。
6. **尊重品牌边界**：学习设计语言，不复制品牌 Logo、专有插画、受保护图片或整套产品界面；项目最终应形成适合 legado-E 的独立视觉系统。
7. **提交时说明依据**：在 PR 描述中写清楚参考了哪些设计特征、实际改动了哪些页面/资源，以及如何验证；不要只写“参考某品牌优化 UI”。

### 17.4 给后续 AI 的执行提示

用户已说明：**自己已经 fork 了 legado-E 与 Stringers 这两个仓库**。因此，今后只要涉及 legado-E 的 UI 设计、页面改版、组件视觉或动效参考，优先直接进入用户 GitHub 账号下的 Stringers fork 查找和提取资源；不要只看上游仓库，也不要要求用户重复提供已经 fork 的资料。

执行前先核对用户 fork 的实际仓库路径、默认分支和当前目录结构；不要凭仓库名猜路径。如果当前 GitHub 连接看不到该 fork，明确说明访问限制，再使用已知上游资源作备选，不要假装已经读取用户 fork。

建议流程：
1. 先明确页面任务与信息层级，再从用户 fork 中选一到两个相关设计参考。
2. 读取对应设计规范和素材说明，提取颜色、字体、间距、圆角、阴影、图标、组件结构及交互状态；需要时整理为项目自己的 `DESIGN.md`。
3. 将设计语言转译为 legado-E 当前 Android 原生技术栈可用的主题、颜色资源、Typography、尺寸/间距、Shape 和组件状态；不要把网页 CSS、SwiftUI 或 Expo 代码直接照搬进 Kotlin/View 项目。
4. 优先复用项目已有架构与组件；没有必要时不要新增依赖。
5. 保持功能、数据兼容、无障碍与深浅色主题不回退；视觉改造与功能改动分开审查。
6. 学习设计语言，不复制品牌 Logo、专有插画、受保护图片或整套产品界面。
7. PR 描述写清参考来源、实际改动和验证结果。

**参考资料是输入，不是实现结果；最终必须以用户明确要求、项目现有代码和可验证行为为准。**

本次仅把资源与使用方法写入交接文档；未安装 Skill、未引入第三方依赖、未修改应用 UI，也未宣称已验证该 Skill。


## 18. 2026-12-24 当前状态校准与 Release 结果

- 当前 `main` HEAD：`f4d09869294833d926fd4ebf241626f56bd9d453`（PR #22 合并提交）。
- PR #19、#20、#21、#22 均已合并；PR #22 将倒数日标题上限调整为 500 KiB，按 UTF-8 字节数校验，并增加边界测试代码。
- Release Run `51293120557`（#81）成功：版本校验、Web 资源构建、JDK/Gradle/Android SDK、正式签名 APK 构建、包名/版本/签名/对齐校验、Release 发布及发布后校验均成功。
- 已核实 Release Tag：`3.202612231703`；资产：`legado_3.202612231703.apk`，大小 26,151,149 bytes。
- 随后的 Run `51310870122`（#82）和 `51311396631`（#83）在版本检查阶段因同一提交已经有 Tag `3.202612231703` 而主动失败；没有进入 APK 构建步骤。更早的 Run `51276613955`（#79）属于此前的 Kotlin import 编译错误，已由 PR #21 修复，不要与本次重复发布拦截混为一谈。
- 第 16 节关于当时无法启动 workflow_dispatch、尚无新 Run 的记录是历史状态；**现已被本节后续成功发布结果取代**。
- 本次交接更新只增加 Stringers 设计资源说明并校准状态；不修改 Android 代码、不修改唯一 Release workflow、不触发新的构建。


## 19. 2026-12-24 倒数日主页纸感视觉改版（进行中）

- PR #24 已按用户明确要求直接合并，Squash commit：`bbe559c50b877b5eb76c859c8d755ead757cb64c`。**该 PR 的 Gradle 编译和单元测试没有运行**；不要把合并状态描述为验证通过。
- 用户本次明确要求：只重设计 CountAway / 倒数日主页，不改阅读器书架及其他页面。
- 设计参考已从用户 fork `meilide38/stringers` 实际读取：
  - `design-md/field-notes/DESIGN.md`：账本/记事本结构、纸张与墨色、细线分隔、少装饰、清楚的数字层级。
  - `design-md/claude/DESIGN.md`：暖象牙白底色、衬线标题与无衬线正文、克制的陶土色强调。
- 当前开发分支：`design/countdown-home-paper-ledger`；Draft PR #25：<https://github.com/meilide38/legado-E/pull/25>；设计提交：`e1bb620a15647dd6172a10dd65e9f67d4f5e02c4`。
- 当前改动只触及倒数日主页布局、主页事件行、主页专用颜色与 drawable：
  - 重排主页顶部：标题/语言与主题切换、备份操作条、备份状态、搜索、事件列表、撤销条与新增按钮。
  - 保留既有 View ID 和 MainActivity 点击处理，目标是保留搜索、语言/主题切换、导入导出、WebDAV 上传/恢复、紧凑布局和新增事件行为。
  - 新增 `home_countdown_colors.xml`（含 night 资源）和 `home_paper_*` drawable；**不要修改全局 countdown 颜色、主题、书架或其他页面资源**。
  - 事件行改用主页专属纸色背景、细边线、数字区域和图标底。
- 视觉方向：米白纸面、深墨文字、浅棕细线、少量陶土色；避免渐变、毛玻璃、大面积彩色和通用仪表盘卡片堆叠。
- 当前尚未完成：完整 diff 审查、资源引用/布局检查、PR 创建、Gradle 编译与单测。**未运行构建，未触发 Release，未修改唯一工作流或签名配置。**
- 下一步：核对分支实际差异与资源引用，确保只改主页；创建单独 UI PR。保持仓库唯一工作流规则，不为日常 PR 新增 workflow。

## 20. 2026-12-25 倒数日视觉统一到阅读侧基准（已获授权发布）

- **用户明确要求**：以阅读侧为主基准统一倒数日功能风格与组件语言；不动数据与业务；完成后直接跑 GitHub Actions 正式 Release 并交付安装包。
- **状态校准**：`main` 在 2026-12-23 已由 `75ed0b9c`（`Squash all downstream changes into one commit`）压平历史；PR #23（Stringers 设计参考）、#24（倒数日同步与 WebDAV 数据安全加固）、#25（纸感账本主页）均已合并；最新 Release 为 `3.202612240044`。第 2、18、19 节中的旧基线与进行中记录以本节及实际 GitHub 状态为准。
- **实现方式（纯资源层，未改 Kotlin 业务逻辑、未改 View ID、未改书架/阅读页）**：
  - `values/countdown_colors.xml` 与 `values-night/countdown_colors.xml`：全部语义色改为别名引用阅读侧全局色（`background`、`background_card`、`background_menu`、`primaryText`、`secondaryText`、`primary`、`primaryDark`、`bg_divider_line`、`error`、`success`、`launcher_background`、`btn_bg_press` 等），桌面小组件强调色同步改为阅读蓝。
  - `values/home_countdown_colors.xml` 与 `values-night/home_countdown_colors.xml`：保留 `home_*` 名称作别名映射到 `countdown_colors.xml` 语义色，使纸感主页颜色与倒数日其余页面及阅读侧一致，避免大规模改代码引用。
  - 9 个 `home_paper_*` drawable：改为阅读/倒数日通用组件语言（16dp/14dp/12dp 圆角、`@color/surface` / `@color/surface_secondary` / `@color/accent_soft` 填充、`@color/outline` 细边、`@color/btn_bg_press` 波纹、主按钮 `@color/countdown_accent`）。
  - 其余倒数日 drawable（`button_primary/secondary/destructive`、`surface_card_clickable`、`icon_button`、`language_chip_*`、`calendar_day`）的硬编码绿/青波纹统一改为 `@color/btn_bg_press`。
  - `countdown_activity_main.xml`、`item_countdown.xml`：去掉 serif 与 sans-serif-condensed 等纸感专用字体，标题 32sp→20sp、副标题 9sp→12sp、分组标签 8sp→11sp，对齐阅读侧字号层级。
  - `values/countdown_styles.xml` 与 `values-night/countdown_styles.xml`：`navigationBarColor` 对齐阅读侧 `@color/navigation_bar_bag`。
- **验证**：XML 语法与全部倒数日资源引用校验通过（26 个相关 XML，0 个未解析引用，无别名循环）；沙箱无 Android SDK，编译与单测由正式 Release 工作流验证。
- **未改动**：Markdown 备份、WebDAV 同步、存储 schema、事件计算、通知、桌面小组件业务与用户可选背景预设；唯一 Release 工作流与签名配置。
- **发布结果（2026-12-25 01:25 GMT+8）**：用户明确授权后从 `main` 手动触发 `signed-release.yml`（Run `51632978566`，提交 `7991d20`），运行成功；Release Tag `3.202612250118`，资产 `legado_3.202612250118.apk`（26,155,481 bytes），SHA-256 `ff4d92cad2465c24290c42fc5c5f474c8c51eca8ef22b6e0a232dc6f4f40223c`。安装包已交付用户；真机视觉与交互仍待用户确认。

## 21. 2026-12-25 倒数日文字再清楚一档（仍对齐阅读）

- **用户要求**：倒数日页面的字再明显一点，但观感仍要和阅读差不多。不要退回纸感大标题。
- **原因**：3.202612250118 对齐阅读后，标题已是 16/20sp，但次要文字用了 `tv_text_summary`（日间约 54% 灰）和 10–12sp，比阅读正文和书架摘要都淡。
- **改动（只动倒数日文字，不动书架、阅读页、数据与小组件）**：
  - 日间 `secondary_text`：`#C2000000`（76% 黑，低于 `primaryText` `#de000000`）。
  - 夜间 `secondary_text`：`#E6FFFFFF`（90% 白，低于 `primaryText` 纯白）。`home_pencil` 跟着变。
  - 页标题 20sp → 22sp、`sans-serif-medium`；副标题 12→14sp；备份时间 12→13sp；空状态说明 14→15sp。
  - 分组标签 11→13sp；事件说明与时刻 13/12→14sp；日历跨度 12→14sp。事件标题保持 16sp 粗体，与书架书名同级。
  - 天数旁的文字 10→13sp（`HomeCountTextView`）；数字仍是 24sp。副标题相对字号 0.78→0.88。
- **未改动**：事件计算、存储、通知、WebDAV、小组件、唯一 Release 工作流。
- **发布结果（2026-12-25）**：从 `main` 提交 `aed53d1` 手动触发 `signed-release.yml`（Run `51757825034`），成功。Release Tag `3.202612251648`，资产 `legado_3.202612251648.apk`（26,155,515 bytes）。误触发在旧提交上的 Run `51757791864` 已取消。

## 22. 2026-12-25 倒数日再放大、整页提亮

- **用户要求**：上一版仍然太小。倒数日界面全部字体明显放大，颜色更深、更亮，老年人也能看清。不再要求贴近阅读侧的小字号。
- **字号**：主页标题 32sp，事件标题 24sp，说明/搜索/副标题约 18–20sp，天数数字 36sp、旁边的字 18sp。编辑页、日历、弹窗、WebDAV 同步加大。
- **颜色（只改倒数日语义色，不动书架和阅读页）**：
  - 日间：底 `#F4F8FF`，卡片白，字 `#111111` / `#1A1A1A`，强调 `#0A5FCB`。
  - 夜间：底 `#3C4A63`，卡片 `#4E5E7A`，字纯白，强调 `#9AD4FF`，按钮字用深色 `#082033`。
- **未改动**：事件计算、存储、通知、小组件布局、唯一 Release 工作流。

## 23. 2026-12-25 倒数日色彩与组件语言统一回阅读侧基准

- **用户要求**：把倒数日功能和阅读的风格保持统一。
- **对应提交**：`2432e50`（代码与本节文档同批，已推送 `main`）。
- **设计取舍**：以阅读侧全局色板为主基准收回第 22 节自造的蓝灰画板；**保留第 22 节明确要求的大字号与高对比文字**，不回退到小字号或 54% 灰的次要文字，兼顾「同一 App 风格」与「老年人也能看清」。
- **改动（仅 2 个颜色资源文件，纯资源层）**：
  - `values/countdown_colors.xml`、`values-night/countdown_colors.xml` 中倒数日语义色全部改为阅读侧已有色名的别名：
    - 背景/卡片/次级块 → `@color/background`、`@color/background_card`、`@color/background_menu`（日 `#FAFAFA`/`#F5F5F5`/`#EEEEEE`，夜 `#212121`/`#303030`/`#424242`）；
    - 正文与次要文字 → `@color/primaryText`（日 `#de000000`、夜 `#ffffffff`，保持最高对比）；
    - 强调色 → 日 `@color/primary`（`#039BE5`）、夜 `@color/md_light_blue_300`（`#4FC3F7`，与阅读侧夜间小组件强调色及 `widget_dark_accent` 一致）；强调文字 → 日 `@color/primaryDark`、夜 `@color/md_light_blue_300`；按钮反色 → 日 `@android:color/white`、夜 `@color/tv_text_button_nor`（`#303030`）；
    - 强调浅底 → 日 `@color/md_light_blue_50`、夜 `@color/md_blue_grey_800`；
    - 描边/分隔 → `@color/bg_divider_line`（日 `#8fe0e0e0`、夜 `#363636`），去掉原先深蓝/亮白蓝的线框感；
    - 状态与启动色继续沿用 `@color/error`、`@color/success`、`@color/launcher_background`。
  - `home_countdown_colors.xml` 原已是别名层，自动跟随；56 个引用倒数日语义色的 drawable/layout/color 资源同步生效；波纹 `@color/btn_bg_press`、16dp 圆角、导航条 `@color/navigation_bar_bag` 本已与阅读侧一致，未改。
- **未改动**：Kotlin 业务代码、View ID、布局字号与结构、书架/阅读页资源、桌面小组件独立文字色、事件计算、存储、通知、WebDAV、唯一 Release 工作流与签名配置。
- **验证**：763 个 XML 语法解析通过、783 处 `@color/` 引用校验通过（仅剩上游既有 `layout/activity_code_edit.xml` 的 `@color/selector_btn_text_color` 未定义，与本次改动无关）、无别名循环；日夜最终色值已逐项核对。沙箱无 Android SDK，**未编译、未跑单测、未构建 APK、未触发 Release**。
- **下一步**：真机确认日/夜视觉与对比度；需要发布时由用户明确授权后手动触发唯一工作流 `signed-release.yml`。

## 24. 2026-12-25 倒数日字体再放大一档

- **用户要求**：「字体搞大一点，再大一点」。在第 22 节大字号基础上继续整体上调约 20%，保持第 23 节统一后的阅读侧色板不变。
- **字号映射（统一档位）**：10→14、12→16、13→17、14→18、16→20、18→22、20→24、22→27、24→29、28→34、30→36、32→38、33→39、36→42sp 等。
  - 主页标题 32→38sp、副标题 20→24sp、搜索 20→24sp、事件标题 24→29sp、事件说明 20→24sp、天数数字 36→44sp、天数旁文字 18→22sp；编辑页标题 36→42sp；日历标题 32→38sp、日期数字 22→27sp；弹窗/按钮 18→22sp、20→24sp。
  - 覆盖 13 个 App 界面布局 + `countdown_styles.xml` / `editor_styles.xml` + 5 个 Kotlin 动态字号处（`HomeCountTextView`、`HomeEventRow` 配套高度、`CalendarActivity`、`EditorChoiceLayout`、`WidgetPinSetupActivity`）。
- **配套容器同步放大**：主页图标按钮 48→54dp、搜索框 56→62dp；事件行 minHeight 112→128dp、日历块 112→128dp、分组头 20→28dp（对应 `home_paper_card_clickable_sectioned.xml` top 20→28dp）；日历格 68→80dp；弹窗操作行 50→60dp；编辑/备份输入框 minHeight 上调 8dp；`HomeCountTextView.preferredTileWidth` 104→122dp；`EditorChoiceLayout` 卡片和图标同步放大。
- **未改动**：阅读侧书架/阅读页资源、桌面小组件实际布局（`widget_countdown_*` / `widget_time_*`，受 Launcher 尺寸约束）、阅读侧色板与第 23 节颜色别名、事件计算、存储、通知、WebDAV、唯一 Release 工作流。
- **验证**：763 个 XML 语法与 783 处颜色引用校验通过（仅剩上游既有 `activity_code_edit.xml` 的一处未定义引用，与本次无关）；Kotlin 仅修改数值常量，无新增 API 或依赖。沙箱无 Android SDK，**未编译、未跑单测、未构建 APK、未触发 Release**。
- **下一步**：真机确认大字后主页/事件行/日历/编辑页是否仍有裁切或换行拥挤；需要发布时由用户明确授权后手动触发 `signed-release.yml`。

## 25. 2026-12-25 倒数日暗色主题对齐阅读侧橙红配色

- **用户要求**：用户当前使用阅读侧「暗色主题」（提供截图：近黑页面、深灰弹窗、橙红强调色、白色文字），希望倒数日也用这套。
- **取色依据**：阅读侧 `ThemeConfig.applyTheme()` 暗色分支与 `values-night/colors.xml`：背景 `@color/background` (`md_grey_900` `#212121`)、卡片/底栏 `@color/background_card` (`md_grey_850` `#303030`)、强调色 `@color/accent` (`md_deep_orange_800` `#D84315`)。此前倒数日夜间强调色为蓝阶 `#4FC3F7`，与截图不符。
- **改动**：
  - `values-night/countdown_colors.xml`：`countdown_accent` → `@color/accent` (`#D84315`)、`accent_text`/`countdown_accent_text` → `@color/md_deep_orange_300` (`#FF8A65`)、`accent_soft` → `@color/md_brown_900` (`#3E2723`)、`on_accent` → `@android:color/white`；背景/卡片/次级块/正文/描边保持阅读侧暗色基准。
  - `values/countdown_colors.xml`：深色桌面小组件强调色 `widget_dark_accent` → `@color/md_deep_orange_300`，与暗色界面一致（浅色小组件仍为阅读蓝）。
  - `ui/ThemeManager.kt`：`currentTheme()` 在未手动设置倒数日主题时，默认跟随阅读侧 `AppConfig.isNightTheme`（阅读侧暗色主题 → 倒数日暗色；亮色/E-Ink → 倒数日亮色）；倒数日主题菜单的手动选择仍优先。
- **边界**：强调色使用阅读侧 `@color/accent` 资源默认值，不会动态读取用户在阅读侧「主题设置」中另行自定义的任意强调色；如需实时跟随自定义色需另做运行时换色。
- **验证**：763 个 XML 语法与 783 处颜色引用校验通过（仅剩上游既有 `activity_code_edit.xml` 的一处未定义引用，与本次无关），日夜最终色值已逐项核对；`ThemeManager` 仅改默认回退分支，无新增依赖。沙箱无 Android SDK，**未编译、未跑单测、未构建 APK、未触发 Release**。
- **下一步**：真机确认暗色倒数日与阅读侧橙红观感一致；需要发布时由用户明确授权后手动触发 `signed-release.yml`。

## 26. 2026-12-25 合并确认与正式 Release 发布

- **用户要求**：「确认合并，apk 发布到 release 上」（明确授权发布）。
- **合并状态确认**：无开放 PR；第 22–25 节对应 4 个提交（`2432e50`、`6a130e0`、`eb6f33a`、`b88dc50`）已全部在 `main`，本地与 `origin/main` 一致于 `b88dc5077577df46e19e84a8ed02f452937e523c`。
- **发布结果**：从 `main` 手动触发唯一工作流 `signed-release.yml`（Run `51780346552`，耗时 10m44s，全部步骤成功，包含签名/zipalign/包名/versionCode/基线证书校验及发布后回读校验）。
  - Release Tag：`3.202612251949`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612251949>
  - APK：`legado_3.202612251949.apk`，26,155,505 bytes，SHA-256 `254f477ce2847e793856285d389535a04bd49066f0c7c6bd2d61f0bdadb898ad`
  - Android versionCode：`1014192389`；包名 `io.legado.app.release`；签名证书 SHA-256 `0193065916df2d235d27f312075d113b9fcc54df4441a73e4d65143687b5cd96`（与基线一致，可覆盖安装旧正式版）。
  - APK 已下载到 `/workspace/legado_3.202612251949.apk` 交付用户；Gradle 编译与单测由该工作流实际验证通过。
- **下一步**：真机确认放大字号、阅读侧暗色橙红配色与主页/日历/编辑页排版；如需调整强调色动态跟随用户自定义主题色，作为新需求处理。

## 27. 2026-12-25 清理历史 Release

- **用户要求**：「就只保留最新的 release，其他都删掉」；经确认仅删 Release、保留 Git Tag。
- **执行**：删除 15 个旧 Release 及其 APK 资产（`3.202612251704`、`3.202612251648`、`3.202612250118`、`3.202612240044`、`3.202612231703`、`3.202612231536`、`3.202612220434`、`3.202612220329`、`3.202612220109`、`3.26.121713`、`3.26.121712`、`3.26.121711`、`3.202612180132`、`3.26.121702`、`3.26.121701`）。
- **结果**：GitHub Release 仅剩 `3.202612251949`（`legado_3.202612251949.apk`）；18 个 Git Tag 全部保留，最新 Tag 仍为 `3.202612251949`，不影响 `signed-release.yml` 的版本递增与重复发布校验。
- **未改动**：代码、`signed-release.yml`、签名配置、本地交付的 APK。

## 28. 2026-12-27 倒数日增加 To Do 界面与 Markdown 渲染（一体双空间）

- **用户要求**：倒数日为第一个界面，增加 To Do 作为第二个界面；左右滑动或点底部「倒数日」「To Do」标签切换；倒数日条目支持 Markdown 渲染。用户最终明确：**To Do 不是另起一套独立系统，而是在倒数日基础上加一个功能，把倒数日这一个界面整体放到另一边并叫 To Do；两边是一体的，存储、WebDAV 同步合并、Markdown 备份等机制完全沿用**。
- **基线校准**：`main` HEAD `38527e4`（`docs: record historical release cleanup in handoff`），无开放 PR；采用匿名克隆，未使用用户提供的 GitHub 凭证。
- **Markdown 渲染（纯 Kotlin Spannable，无新依赖）**：
  - 新增 `ui/MarkdownText.kt`：支持行内粗体/斜体/删除线/行内代码/白名单链接，以及块级标题、列表、任务列表、引用、分割线、代码块；链接仅着色加下划线，不抢列表行点击。
  - `CountdownEventAdapter`：标题/小标题用 `renderInline` 渲染；`event.body` 在列表卡片中以 Markdown 预览显示（前 6 行、最多 4 行可见）。
  - `item_countdown.xml` / `HomeEventRow.kt`：新增 `eventBodyPreview`，纳入自定义测量与布局，保留全部既有 View ID。
  - `EditorActivity` / `activity_editor.xml`：正文标签旁新增「预览 Markdown」按钮，弹窗内渲染并允许点击链接。
- **一体双空间（最终实现）**：
  - `model/CountdownEvent.kt`：新增 `space` 字段（`SPACE_COUNTDOWN = "countdown"` 默认、`SPACE_TODO = "todo"`）与 `normalizeSpace()`；`data/CountdownStorageCodec.kt` 读写可选 `space` 字段，**存储 schema 保持 10**，旧数据/旧备份默认归入倒数日，WebDAV 与 `.md` 备份无损兼容。
  - `ui/EditorActivity.kt`：新增 `EXTRA_SPACE`，新建事件按当前页写入 `space`，编辑既有事件保留原归属；`ui/HomeEventActions.kt` 复制事件时沿用原 `space`。
  - `res/layout/countdown_home_list_page.xml`：抽出可复用的搜索/列表/空状态/新增按钮布局；`countdown_activity_main.xml` 顶部工具栏与备份/撤销条共享，`HomePager` 内两页 include 同一布局；新增 `ui/HomePageController.kt` 分别绑定两页（各自搜索词、过滤、空状态文案、新增按钮，共用 `CountdownEventAdapter`）。
  - `ui/MainActivity.kt`：顶部标题/副标题随页切换，按 `space` 过滤事件并渲染两页，新增按钮传对应 `space`，`HomeEventActions` 撤销后聚焦当前页新增按钮。
  - `ui/HomePager.kt`：双页横向滑动容器，按方向拦截手势、跟随拖动、阈值/速度切页；底部双标签点击与滑动双向同步，当前页保存到 `onSaveInstanceState`；返回键在 To Do 页先回倒数日页。
  - **同步与合并零新增代码**：两页共用同一个 `CountdownRepository`、同一份 `countaways.md` 与 `CountdownSync`/`CountdownMerge`/`WebDavBackupEngine` 备份链路，因此 `updatedAt` 合并、删除 tombstone、WebDAV 近实时同步、手动 `.md` 备份、WebDAV 版本备份、通知与小组件全部天然沿用。
  - 中英文字符串同步维护 `values/countdown_strings.xml` 与 `values-zh-rCN/countdown_strings.xml`（保留 `tab_*`、`todo_page_*` 等 9 条）。
  - 已移除早期独立实现（`todo/TodoItem.kt`、`TodoRepository.kt`、`TodoAdapter.kt`、`ui/TodoPanel.kt` 与 3 个独立 To Do 布局），避免双套数据维护。
- **验证状态**：XML 语法、资源引用、字符串对齐、Kotlin 括号平衡与新增行宽检查通过。**沙箱无 Android SDK，未编译、未跑单测、未构建 APK、未触发 Release**；编译与单测由正式 Release 工作流验证。
- **首次 Release 失败与修复**：Run `52054039567`（提交 `cce3902`）在 `:app:compileAppReleaseKotlin` 报 `HomeEventRow.kt:210 Unresolved reference 'timedBandHeight'`（Markdown 正文预览改造时 `onLayout` 引用了 `onMeasure` 的局部变量）；已在 `onLayout` 中补算同名局部变量修复，其余步骤（版本/重复发布/签名/单工作流检查）均通过。
- **发布结果（2026-12-27 12:15 GMT+8）**：用户明确授权后从 `main` 提交 `ddbd0ca` 重新触发唯一工作流 `signed-release.yml`（Run `52054508067`，约 5 分钟，全部步骤成功，含正式签名、包名/版本/证书/zipalign 校验与发布后回读校验）。
  - Release Tag：`3.202612271206`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612271206>
  - APK：`legado_3.202612271206.apk`，26,161,333 bytes，SHA-256 `6ac38e77b83463de1ee8f1105c9251b10aa0a86dced6f7d3b528a83b3006a9a8`
  - APK 已下载到 `/workspace/legado_3.202612271206.apk` 交付用户；Gradle 编译与单测由该工作流实际验证通过。
- **下一步**：真机确认左右滑动、底部双标签、两页各自的搜索/新增/编辑、Markdown 渲染与大字排版；如需调整 To Do 页文案或交互，作为新需求处理。

## 29. 2026-12-28 首页与 To Do 页精简与大字适配

- **用户要求**：按截图红圈删除、黄圈缩小；To Do 界面同样处理。两页共用顶部栏、工具栏、搜索框、分组标题、添加按钮和底部标签，因此改动同时作用于两页。
- **删除（红圈）**：`countdown_activity_main.xml` 移除 `homeResumeTitle` / `homeResumeSubtitle`（含 To Do 页的「To Do / 待办清单 · 支持 Markdown」）与 `homeBackupTimes`（「上传 … · 恢复 …」同步状态行）；`MainActivity.kt` 同步移除对应字段、`renderHomeBackupTimes()` 及调用点、无用 import。
- **缩小（黄圈）**：语言/主题按钮 54dp→36dp；工具按钮行高度 58dp→40dp、按钮 54dp→36dp、图标字号相应缩小；搜索框 62dp→40dp、24sp→16sp；分组标题「即将到来 ↓」22sp→15sp；「添加事件 / 添加 To Do」按钮 minHeight 60dp→40dp、24sp→16sp；底部双标签 62dp→40dp、24sp→16sp；外层与撤销条边距同步收紧。
- **验证**：XML 语法、资源引用、已删除 ID 残留引用、Kotlin 括号平衡与新增行宽检查通过；Gradle 编译与单测由 Release 工作流验证。
- **发布结果（2026-12-28 00:35 GMT+8）**：提交 `2337c40` 触发唯一工作流 `signed-release.yml`（Run `52137374353`，全部成功）。
  - Release Tag：`3.202612280025`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612280025>
  - APK：`legado_3.202612280025.apk`，26,160,626 bytes，SHA-256 `604ce718b74cf05487a56602091ba0a1632171d7fcdca4f69e4fb5b7225071fe`，已下载到 `/workspace/legado_3.202612280025.apk` 交付用户。

## 30. 2026-12-28 编辑器精简与标题完整显示

- **用户要求**：按截图圈选删除编辑器中的「类型」九宫格、「Subheading / 正文备注 + 预览 Markdown」以及「重复 / 提醒」三组控件；并把标题显示得更全。
- **布局（`activity_editor.xml`）**：移除 `typeGrid`、`presetPreservedNotice`、`customIconSection`、`iconButton`、`subtitleLabel`/`subtitleInput`、`bodyLabel`/`bodyInput`/`bodyPreviewButton`、`repeatSection`/`repeatSpinner`、`reminderSection`/`reminderSpinner`；保留标题、计数模式、日期、时间、日程摘要、保存/分享/删除。`titleInput` 去掉 `maxLines="2"` 限制，字号 27sp→22sp，minHeight 72dp→56dp，`gravity="top|start"`，长标题可完整换行显示。
- **代码（`EditorActivity.kt`）**：同步移除上述控件字段、类型网格/图标选择/重复与提醒微调/正文预览弹窗等逻辑，以及对应的权限请求与提醒调度提示；编辑既有事件时 `subtitle`、`body`、`type`、`icon`、`repeatRule`、`reminder` 原值保持读写不丢失，切换正计时时按原有规则重置重复与提醒；状态保存与恢复、大标题保护、日期/时间选择器、冲突检测、分享、删除与返回未保存提示均保留。
- **验证**：XML 语法、资源存在性、已删除 ID 残留引用、Kotlin 括号平衡、行宽与未使用 import 检查通过；编译与单测由 Release 工作流验证。
- **发布结果（2026-12-28 00:53 GMT+8）**：提交 `15ceac7` 触发唯一工作流 `signed-release.yml`（Run `52139803500`，全部成功）。
  - Release Tag：`3.202612280045`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612280045>
  - APK：`legado_3.202612280045.apk`，26,143,040 bytes，SHA-256 `596989eb7877b9e152cb5e59b4d3073368632acbe7f36b85d3bd0698ef7269b0`，已下载到 `/workspace/legado_3.202612280045.apk` 交付用户。

## 31. 2026-12-28 顶栏图标合并与卡片数值上下排列

- **用户要求**：把卡片里并排的「岁月差」与「天数」改成上下两块；把顶部 language/theme 与工具图标合并成一列，释放空间。两页共用布局，改动同时作用于倒数日与 To Do。
- **顶栏（`countdown_activity_main.xml`）**：移除单独的语言/主题按钮行，将 `languageButton`、`themeButton` 移入工具按钮所在的 `HorizontalScrollView` 行，7 个图标排成一排，省去一整行高度；所有 View ID 保持不变。
- **卡片（`HomeEventRow.kt`）**：`eventCalendarSpan` 改为按内容自适应高度（最低 52dp、宽 128dp），与 `eventCountTile`/`eventStatus` 上下堆叠，右边缘对齐、间距 6dp；`rightPanelWidth` 由两者相加改为取最大值，左侧标题/正文横向空间增加约 128dp；`upperHeight`、`onLayout`、`actions` 定位同步按数值列总高计算。
- **验证**：XML 语法、资源引用、顶栏 ID 完整性、Kotlin 括号平衡与新增行宽检查通过；编译与单测由 Release 工作流验证。
- **发布结果（2026-12-28 01:12 GMT+8）**：提交 `4f0a32d` 触发唯一工作流 `signed-release.yml`（Run `52141927088`，全部成功）。
  - Release Tag：`3.202612280103`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612280103>
  - APK：`legado_3.202612280103.apk`，26,143,049 bytes，SHA-256 `81a56d6bd208a8e30ac6eab0fcbf9da6bcf9dd4e64c8fe83f68b217ddd2a3ae4`，已下载到 `/workspace/legado_3.202612280103.apk` 交付用户。




## 32. 2026-12-29 顶栏增加应用内字体大小调节

- **用户要求**：在顶栏右侧圈出的空位加入调节字体大小的选项，提供更多调节字体大小的可能性（截图对应倒数日页，To Do 页共用同一顶栏与列表）。
- **入口**：`countdown_activity_main.xml` 在工具图标行末尾（语言/主题按钮之后）新增 `homeFontButton`（36dp「Aa」，位于红圈空位），点击弹出字体大小面板；两页共用，切换页后设置保持一致。
- **面板（`countdown_font_scale_dialog.xml` + `MainActivity.showFontScalePicker()`）**：
  - 「整体字号」65%–200%、「正文与备注」60%–160%，均按 5% 步进（共 28/21 档，远多于系统字体档位），支持滑块拖动与 −/+ 微调，实时预览并写入 `countaway_ui` 偏好（`font_scale_overall_percent` / `font_scale_body_percent`）。
  - 快捷预设：偏小 80%、标准 100%、偏大 125%、特大 150%，一键同时重置正文为 100%；点击「完成」关闭。
- **应用范围**：新增 `ui/HomeFontScale.kt` 统一按 `COMPLEX_UNIT_SP` 缩放（与系统 fontScale 叠加）。`HomeEventRow.bindFontScale()` 覆盖分组标题、事件标题、日期/元信息、时间明细、日历跨度、Markdown 正文预览；`HomeCountTextView.bindFontScale()` 覆盖数字块字号、宽度与高度；`CountdownEventAdapter` / `HomePageController` 将缩放传给两页列表、搜索框、添加按钮与空状态；`MainActivity.applyHomeFontScale()` 覆盖顶栏图标、底部双标签、撤销条；`EditorActivity` 标题输入框同步跟随（上限 140%）。UI 控件字号设上限避免 40dp 容器溢出，卡片内容不设上限。
- **验证**：新增/修改 XML 语法、资源与字符串对齐、View ID 引用、Kotlin 括号平衡检查通过；沙箱无 Android SDK，编译与单测由 Release 工作流验证。
- **发布结果（2026-12-29 18:17 GMT+8）**：提交 `e0dd5c6` 触发唯一工作流 `signed-release.yml`（Run `52497236354`，全部成功，编译与单测通过；同期合并了远端 4 个 CountAway 本地 Web API 提交）。
  - Release Tag：`3.202612291805`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612291805>
  - APK：`legado_3.202612291805.apk`，26,165,223 bytes，SHA-256 `547b3c8c9eb78bcd8d2baeb34e5040b2b3a1fb267861bff6cbc94ab22df32e46`，已下载到 `/workspace/legado_3.202612291805.apk` 交付用户。

## 34. 2026-12-29 回退到 3.202612291805

- **用户反馈**：认为 3.202612291805 之后新加入的功能不好用，要求功能与版本回退到 `3.202612291805`。
- **处理**：以可逆的 revert 提交撤销第 33 节的 6/30 主轴年度时间线相关三次提交（`cf11028`、`d80c2ab`、`178c5f5`），删除 `HomeAxisView.kt`，恢复 `countdown_home_list_page.xml` 中的 `ListView`、`HomePageController.kt` 的 `CountdownEventAdapter` 绑定与原有字符串，工作区代码与 `2564e9e`（3.202612291805 发布时状态）逐字节一致。
- **保留**：`3.202612291805` 及之前的全部功能（倒数日 / To Do 双页、Markdown、WebDAV 同步与合并、顶栏 Aa 字体调节、CountAway 本地 Web API）。
- **交付**：`/workspace/legado_3.202612291805.apk`（26,165,223 bytes，SHA-256 `547b3c8c9eb78bcd8d2baeb34e5040b2b3a1fb267861bff6cbc94ab22df32e46`）。未触发新的 Release 构建，GitHub 上 `3.202612291930` 的 Release/Tag 暂保留。

## 35. 2026-12-29 最终卡片方案原生落地（审查 ≡ 展开残留 + 删除正文预览）

- **审查结论**：用户圈出的顶栏 `≡` 是原版 CountAway 的「紧凑 / 展开行布局」切换（`homeLayoutToggle` → `MainActivity.toggleRowLayout()` → `compact_rows` 偏好 → `CountdownEventAdapter.setCompactRows()`）。展开态（`compactRows=false`）下 `getView()` 会放开 `eventBodyPreview`（`event.body` 前 6 行 Markdown 渲染，`HomeEventRow` 排在卡片上半部分下方）、`eventMeta`、`subtitle`、`eventTimeDetail` 与图标/分组标题；截图里灰底的 `2029-06-25`（行内代码）和橙色 `21.` `22.`（有序列表编号）就是正文预览，不是新字段。
- **卡片内容（`item_countdown.xml` + `HomeEventRow.kt` + `CountdownEventAdapter.kt`）**：
  - 最高处 `eventTitle` 只显示标题前 6 个非空白字符，超出部分追加橙色 `…`；不足 6 字不加省略号。
  - 新增 `eventTitleRemain`（虚线圆角小框 `home_paper_remain_box.xml`），放第 7 字起的剩余标题、小字完整折行展示不省略，带橙色「续」标记。
  - 删除 `eventIcon`、`eventMeta`、`eventBodyPreview`、`eventTimeDetail`、`eventSectionLabel` / `eventSectionLine`、`eventActions` 的 notch 绘制；右侧仅保留 `eventCalendarSpan` 与 `eventCountTile`（含 `eventStatus` / `eventArrival`）上下两块。
  - 删除 `homeLayoutToggle`（≡）按钮、`toggleRowLayout()` / `renderLayoutToggle()`、`compactRows` 偏好与 `setCompactRows()` 全链路；**正文数据不删**，`.md` 备份、WebDAV 同步与合并、编辑器、通知、小组件原样保留。
  - `HomeEventRow` 简化为 `FrameLayout` 子类，保留 `bindFontScale` / `bindTimedCompact`、右侧 TouchDelegate 与数值块自适应宽度。
- **时间方向与 To Do 隐藏**：
  - `CountdownEventOrder.sortedForDisplay()` 将近期事件排序由升序改为降序，整张列表自上而下为「远未来 → 近未来 → 近过去 → 远过去」，从下往上读即时间推进方向（2005→2006→2007→2026→2027）。
  - `countdown_home_list_page.xml` 新增顶部「时间从下往上推进 ↑」提示（`home_time_axis_note`）、右边缘渐变细轴（`home_time_axis.xml`）与向上箭头；ListView 右侧留 16dp 内边距避免遮挡。
  - `countdown_activity_main.xml` 移除 `todoPage` 与 `tabTodo`，底部只显示「倒数日」；`MainActivity` 只创建倒数日页控制器，`HomePager` 只剩一页不可滑动。To Do 空间、过滤、双页机制与数据保留不删。
- **验证**：XML 语法、资源定义、已删除 ID 残留引用、Kotlin 括号平衡与新增行宽检查通过；沙箱无 Android SDK，编译与单测由正式 Release 工作流验证。
- **首次构建失败与修复**：Run `52523209187`（提交 `03c69d2`）在 `:app:compileAppReleaseKotlin` 报 `HomePageController.kt:74/75 Unresolved reference 'root'`（构造参数未声明为属性）；将 `root: View` 改为 `private val root: View` 修复（提交 `b1b32f5`）。
- **发布结果（2026-12-29 20:48 GMT+8）**：提交 `b1b32f5` 触发唯一工作流 `signed-release.yml`（Run `52523971516`，耗时 8m27s，全部步骤成功，含正式签名、包名/版本/证书/zipalign 校验、发布后回读校验）。
  - Release Tag：`3.202612292048`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612292048>
  - APK：`legado_3.202612292048.apk`，26,148,603 bytes，SHA-256 `b0fe06a5e37f73375ce8d673830e8a1f80a17f2428404184511cf26722f91607`
  - APK 已下载到 `/workspace/legado_3.202612292048.apk` 交付用户；Gradle 编译与单测由该工作流实际验证通过。

## 36. 2026-12-30 卡片字号改为 13–25sp 直显 + 「自适应缩小 / 卡片内滑动」二选一

- **用户要求**：不要「偏小/标准/偏大/特大」和百分比这类模糊档位，面板直接显示 `13sp–25sp` 的具体数字（1sp 一档）；卡片文字依然看不清时，提供一个开关在「自适应缩小」（原样）与「卡片内滑动」（固定字号、卡片内上下滑）之间切换。
- **字号偏好（`HomeFontScale.kt`）**：改为 `cardTextSizeSp`（13–25，默认 13，键 `card_font_size_sp`）与 `scrollMode`（默认 false，键 `card_text_scroll_mode`）；删除 `overall/body` 百分比 API，界面其余元素（顶栏、搜索框、底部标签、编辑器等）恢复固定字号。
- **字体大小面板（`countdown_font_scale_dialog.xml` + `MainActivity.showFontScalePicker()`）**：第一行「卡片文字」直接显示 `13sp`～`25sp` 数值与 −/+ 微调、滑块 1sp 步进；第二块「文字放不下时」两个二选一按钮「自适应缩小 / 卡片内滑动」（选中态复用 `language_chip_active`）；删除四项快捷预设与两个百分比滑块。
- **卡片（`item_countdown.xml` / `HomeEventRow.kt` / `HomeTitleScrollView.kt` / `CountdownEventAdapter.kt`）**：左侧标题区改为 `HomeTitleScrollView`（`ScrollView` 子类）。自适应模式把内容高度锁为视口高度，`autoSize` 4sp–所选字号 收缩到刚好放下；滑动模式关闭 auto-size、正文固定为所选 sp（首 6 字标题仍 29sp），超出在卡片内上下滑，滑到顶/底自动把手势交还外层列表，轻点/长按转发给整张卡片；复用行时回到文字开头。右侧数字块、卡片 184dp 高度、时间轴与排序均未改动。
- **验证**：XML 解析、字符串资源中英对齐、面板 View ID 引用、Kotlin 括号与行宽检查通过；沙箱无 Android SDK，编译与单测由 `signed-release.yml` 工作流验证。
- **发布结果（2026-12-30 03:19 GMT+8）**：提交 `e2fa38c` 手动触发 `signed-release.yml`（Run `52593177839`，全部步骤成功，编译与单测通过）。
  - Release Tag：`3.202612300309`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612300309>
  - APK：`legado_3.202612300309.apk`，26,147,399 bytes，SHA-256 `41c88ba28a36507bbbcbef59d07fe5a72045d80f6986e749a4067e0e7bac1ca0`，已下载到 `/workspace/legado_3.202612300309.apk`。

## 37. 2026-12-30 卡片标题收到 27sp 一行 + 标题下加回 yyyy-MM-dd 日期

- **用户要求**：卡片大标题从 29sp 缩到 27sp（在 393dp 宽屏上六个字正好占一行）；把不见了的年月日加回卡片，格式 `2029-06-25`，日期固定显示、不随正文滚动。
- **卡片左侧结构（`item_countdown.xml`）**：原来单个 `eventTitle`（前 6 字 29sp + 正文 autoSize）拆成三段：`eventTitle`（27sp 粗体、单行、autoSize 14–27sp 为窄屏兜底）→ `eventDate`（13sp、`home_date` 灰色、单行、位于滚动区之外）→ `eventTitleScroll`（weight 1）里的 `eventBody`（正文）。
- **颜色（`values` / `values-night` 的 `home_countdown_colors.xml`）**：新增 `home_date = md_grey_500`。
- **绑定逻辑（`CountdownEventAdapter.kt`）**：`MarkdownText.renderInline` 的结果按前 6 个 code point 切成标题与正文（正文跳过前导空白）分别塞进 `eventTitle` / `eventBody`；标题仍加粗并用 `home_ink`；`eventDate` 绑定 `timed?.occurrenceDate ?: value.displayDate` 的 `DateTimeFormatter.ISO_LOCAL_DATE`；卡片无障碍描述加入日期。
- **字号绑定（`HomeEventRow.kt`）**：autoSize / 固定字号（13–25sp 与滑动模式）改为作用在 `eventBody` 上；标题、日期固定；`HomeTitleScrollView` 的 `fitToViewport` 与划到边界交还手势的逻辑未动。右侧数字块、184dp 卡高、时间轴、点击/长按行为不变。
- **宽度验证**：按截图实测卡片宽 348dp，标题区可用 166dp；29sp×6=174dp 折行、27sp×6=162dp 余 4dp 一行（26sp 为余 10dp 的保险档）。
- **验证**：XML 解析、颜色资源、View ID 引用、Kotlin 括号检查通过；沙箱无 Android SDK，编译与单测由 `signed-release.yml` 执行。
- **发布结果（2026-12-30 04:10 GMT+8）**：提交 `347e4d7` 手动触发 `signed-release.yml`（Run `52602053883`，全部步骤成功，编译与单测通过）。
  - Release Tag：`3.202612300359`，链接：<https://github.com/meilide38/legado-E/releases/tag/3.202612300359>
  - APK：`legado_3.202612300359.apk`，26,147,874 bytes，SHA-256 `7c7f281055efcc5997e58f25cca1bae251b30a0e37e35395ea74f1cae0c34b76`，已下载到 `/workspace/legado_3.202612300359.apk`。
