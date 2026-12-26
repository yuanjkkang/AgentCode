# AgentCode 更名技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 1.0 |
| 日期 | 2026-12-26 |
| 对应产品设计 | [rename-agentcode-design.md](rename-agentcode-design.md)（1.0 正式稿） |
| 对应计划条目 | 产品更名，不占用第五期功能条目 |
| 适用范围 | 当前 CodeAuto Java 运行时：CLI、TUI、Web，以及仓库文档和启动脚本 |
| 读者 | 实现、评审、测试 |

本文把更名产品设计落成可实现的技术方案。产品规则以 `rename-agentcode-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md) 中的模式和约束。技术设计确认前不得改代码。

## 1. 背景与目标

当前入口是 `com.codeauto.cli.CodeAutoCli`，命令名 `codeauto`。用户目录由 `RuntimeConfig.homeDir()` 解析，项目目录由 `RuntimeConfig.projectDir()` 解析。配置、会话、MCP、Hooks、忽略文件、压缩产物、记忆、undo 和评估都挂在 `.codeauto` 或 `CODEAUTO_*` 上。检查点写在 `refs/codeauto/checkpoints`。Worktree 分支强制使用 `codeauto/` 前缀。

技术目标：

1. 产品名、命令、包名、Maven 坐标、启动脚本和发布包改为 AgentCode / agentcode / `com.agentcode`。
2. 运行时只读写 `~/.agentcode`、项目 `.agentcode/`、`.agentcodeignore`、`AGENTCODE_*` 和 `agentcode.home`。
3. 启动时若发现旧目录或旧变量，由共用检测器生成一次提示。三端只负责展示，不各自扫描磁盘。
4. 使用者自行把旧目录改成新目录后，旧会话正文里的 `.codeauto/...` 路径映射到 `.agentcode/...`。旧目录仍在时不映射、不读取。
5. 新检查点写入 `refs/agentcode/checkpoints`。列出和恢复时合并旧引用。新建 Worktree 分支使用 `agentcode/`，已有 `codeauto/` 分支仍可打开和删除。
6. 缺 Key、找不到会话的提示改用中文，并写出新路径和新变量名。

非目标：兼容读取旧命令、旧目录、旧环境变量；自动迁移或删除用户磁盘上的旧目录；改工具协议、模式、审批文案；删除或创建 GitHub 仓库。

## 2. 设计约束

1. 复用现有分层。目录和环境变量解析继续收口在 `config`。路径映射放在 `fs`。检查点仍在 `git.GitCheckpointService`。三端只展示提示。
2. 不新建与现有 `config` / `fs` / `git` 并列的“更名专用包”。
3. 旧名字检测只判断存在性，不打开 `settings.json`，不读取 Token。
4. 路径映射必须走 `CanonicalPath`，映射后仍不得逃出当前工作区。搜索、列目录和仓库摘要必须同时排除 `.agentcode` 与残留的 `.codeauto`，避免旧 `settings.json` 里的 Token 被搜出来。
5. Git 调用继续走 `GitProcessRunner`。
6. 注释一律中文。类型名、方法名、命令和对外协议保持原样。
7. 测试通过公共接口验证行为。涉及用户目录的测试继续用系统属性隔离 home，只是属性名改为 `agentcode.home`。
8. 实现中若发现规范缺口，先改 `design-standards.md` 并记录，再改代码。

### 2.1 命名约定

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 产品展示名 | `AgentCode` | 窗口标题、帮助、Web 品牌 |
| 命令和制品 | `agentcode` | `bin/agentcode`、`agentcode-0.1.0-SNAPSHOT-shaded.jar` |
| Java 包 | `com.agentcode` | `com.agentcode.cli.AgentCodeCli` |
| 带产品名的类型 | `AgentCode*` | `AgentCodeCli`、`AgentCodeWebServer` |
| 项目目录 | `.agentcode` | `RuntimeConfig.projectDir` |
| 忽略文件 | `.agentcodeignore` | `PathRuleService` |
| 环境变量 | `AGENTCODE_*` | `AGENTCODE_AUTH_TOKEN`、`AGENTCODE_HOME` |
| 系统属性 | `agentcode.home` | 测试隔离用户目录 |
| 检查点新引用 | `refs/agentcode/checkpoints` | 只向这里写新检查点 |
| 检查点旧引用 | `refs/codeauto/checkpoints` | 只读，用于合并列表和恢复 |
| Worktree 新前缀 | `agentcode/` | 新建分支 |
| Worktree 旧前缀 | `codeauto/` | 已有分支仍视为本产品管理 |

### 2.2 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 包和入口 | `com.codeauto`、`CodeAutoCli`、命令 `codeauto` | 迁到 `com.agentcode`、`AgentCodeCli`、命令 `agentcode` |
| 用户目录 | `codeauto.home` → `CODEAUTO_HOME` → `~/.codeauto` | 只认 `agentcode.home` → `AGENTCODE_HOME` → `~/.agentcode` |
| 项目目录 | `cwd.resolve(".codeauto")`，多处手写字符串 | 一律 `RuntimeConfig.projectDir(cwd)`，值为 `.agentcode` |
| 内置排除目录 | `PathRuleService` 与 `WorkspaceFileAccess` 排除 `.codeauto` | 同时排除 `.agentcode` 和残留 `.codeauto` |
| 环境变量 | `CODEAUTO_MODEL` 等 | 改为 `AGENTCODE_*`，不回退旧变量 |
| 忽略文件 | `.codeautoignore` | `.agentcodeignore` |
| 启动脚本 | `bin/codeauto`、`bin/codeauto.bat` | 换成 `bin/agentcode`、`bin/agentcode.bat` |
| 发布 | `CodeAuto.jar`、`--name CodeAuto`、主类 `com.codeauto.cli.CodeAutoCli` | 改为 AgentCode / agentcode 和新主类 |
| 缺 Key | `authToken is required for Anthropic model mode` | 中文说明改用 `AGENTCODE_AUTH_TOKEN` 或 `~/.agentcode/settings.json` |
| 恢复失败 | `找不到可恢复的会话。` / `找不到要恢复的会话：` | 补一句会话现在保存在 `~/.agentcode` |
| 检查点 | 只读写 `refs/codeauto/checkpoints` | 新写入新引用，列表合并旧引用 |
| Worktree | 强制 `codeauto/`，删除也只认这个前缀 | 新建用 `agentcode/`，打开和删除同时承认旧前缀 |
| 压缩产物路径 | 摘要写入 `.codeauto/compacted/...` | 新摘要写 `.agentcode/compacted/...`；读取时按 4.4 映射 |

## 3. 总体结构

```mermaid
flowchart TD
  launch[AgentCodeCli / TUI / Web / 无头] --> notice[LegacyNameNotice 检测旧名字]
  notice --> assemble[RuntimeAssembler]
  assemble --> home[RuntimeConfig.homeDir]
  assemble --> project[RuntimeConfig.projectDir]
  assemble --> ignore[PathRuleService 读取 .agentcodeignore]
  assemble --> paths[WorkspaceFileAccess / ReadFileTool]
  paths --> remap[LegacyProjectPath 映射旧相对路径或绝对路径]
  assemble --> git[GitCheckpointService / GitWorktreeService]
  notice --> cliHint[CLI 和 无头写标准错误]
  notice --> tuiHint[TUI 首屏或状态区]
  notice --> webHint[Web 终端和页面]
```

启动顺序固定为：解析参数 → 解析工作区 → 检测旧名字并生成提示 → 装配运行时 → 进入对应界面。检测失败不得阻断启动；检测只影响提示。

## 4. 模块设计

### 4.1 包迁移和入口

1. 把 `src/main/java/com/codeauto` 和 `src/test/java/com/codeauto` 整树迁到 `com/agentcode`。所有 `package` 和 `import` 同步替换。
2. `CodeAutoCli` 改为 `AgentCodeCli`，`@Command` 的 `name` 改为 `agentcode`，`description` 改为 AgentCode。
3. `CodeAutoWebServer` 及对应测试类名改为 `AgentCodeWebServer*`。
4. `pom.xml`：`groupId`=`com.agentcode`，`artifactId`=`agentcode`，`name`=`AgentCode`，`mainClass`=`com.agentcode.cli.AgentCodeCli`。
5. `WorkspacePaths.projectRootForBundledBin` 改为检查 `src/main/java/com/agentcode`。
6. 不保留 `com.codeauto` 空壳包，也不保留旧主类别名。

### 4.2 配置、目录和环境变量

`RuntimeConfig.homeDir()` 只按下面顺序取值：

1. 系统属性 `agentcode.home`
2. 环境变量 `AGENTCODE_HOME`
3. `user.home/.agentcode`

不再读取 `codeauto.home`、`CODEAUTO_HOME`、`~/.codeauto`。

`RuntimeConfig.projectDir(cwd)` 返回 `cwd.resolve(".agentcode")`。Hooks、MCP、undo、评估、压缩、项目 Skills、记忆目录都改为调用它，或基于它拼接子路径。禁止再手写 `.codeauto`。

`ConfigLoader` 只读：

- `AGENTCODE_MODEL`
- `AGENTCODE_BASE_URL`
- `AGENTCODE_AUTH_TOKEN`
- `AGENTCODE_MODEL_TIMEOUT_SECONDS`
- `AGENTCODE_CONTEXT_WINDOW`
- `AGENTCODE_STRIP_THINKING`

以及项目 / 用户新目录中的 `settings.json`。优先级保持现状：默认值 → 环境变量 → 项目设置 → 用户设置 → CLI 覆盖。

`CliCharsets` 改读 `AGENTCODE_CLI_CHARSET`。`WebSearchTool` 改读 `AGENTCODE_SEARCH_URL`。`InstructionLoader` 加载用户级 `CLAUDE.md` 时，来源标签改为 `agentcode`。

`PathRuleService` 只读工作区根目录的 `.agentcodeignore`。错误文案同步改名。内置排除目录同时包含 `.agentcode` 和 `.codeauto`。`WorkspaceFileAccess.EXCLUDED_DIRS` 做同样处理。排除旧目录只为防止搜索扫到残留密钥，不表示运行时还会读取旧配置。

### 4.3 旧名字检测

在 `config` 新增 `LegacyNameNotice`。它只回答“要不要提示、提示什么”，不读文件内容。

检测范围：

| 旧名字 | 判定 |
| --- | --- |
| 用户目录 | 始终检查 `user.home/.codeauto` 是否存在。`AGENTCODE_HOME` 指向的目录不当成旧目录 |
| 项目目录 | 启动工作区的 `.codeauto` 存在。Web 若当前执行工作区与启动工作区不同，两个目录都检查 |
| 忽略文件 | 上述工作区根目录的 `.codeautoignore` 存在 |
| 环境变量 | 进程环境中存在任意 `CODEAUTO_` 前缀变量。只记录变量名，不记录变量值 |

只要命中一项，就生成一条中文提示，列出实际命中的旧名字，并给出产品设计第 2 节的自行改名清单。提示中不得出现变量值、文件内容或 Token。

```mermaid
sequenceDiagram
  participant Entry as CLI/TUI/Web/无头
  participant Notice as LegacyNameNotice
  participant Runtime as RuntimeAssembler
  Entry->>Notice: detect(cwd)
  Notice-->>Entry: 空或一条提示
  Entry->>Runtime: assemble(...)
  alt CLI 或无头
    Entry->>Entry: 提示写到标准错误
  else TUI
    Entry->>Entry: 首屏或状态区显示一次
  else Web
    Entry->>Entry: 终端打印一次，页面展示一次
  end
```

同一进程只展示一次。无头任务的标准输出不得夹带这条提示。检测本身失败时忽略提示，继续启动，避免因为权限问题扫目录失败而让主路径停住。

### 4.4 自行改名后的路径映射

在 `fs` 新增 `LegacyProjectPath`。它处理的是“目录已经改名，但旧会话正文还写着旧相对路径”。

映射规则：

1. `LegacyProjectPath` 放在 `fs`，只负责判断和改写路径字符串。`WorkspaceFileAccess.resolveReadable` 和 `resolveWritable` 在规范化之前调用它。`ReadFileTool`、搜索、Web 预览和写工具继续只走 `WorkspaceFileAccess`，不各自改路径。
2. 输入可以是相对路径 `.codeauto/...`，也可以是当前工作区内的绝对路径 `.../.codeauto/...`。
3. 仅当当前工作区不存在 `.codeauto` 目录、并且存在 `.agentcode` 目录时，才把路径中的 `.codeauto` 段换成 `.agentcode`。
4. 映射后的路径仍走 `CanonicalPath` 和工作区边界检查。
5. 若 `.codeauto` 仍存在，不映射。该目录继续留在内置排除名单中，直接读取按路径受保护处理。启动提示已经告诉用户旧名字停用。
6. 新代码写出的路径一律使用 `.agentcode/...`。写入请求若仍带着旧相对路径，按第 3 条同样映射，避免恢复后的写操作落到已经不存在的旧目录。

Web 记忆面板读取项目记忆目录时，只读 `.agentcode/bullets` 和 `.agentcode/reflections`。

模型如果在旧会话恢复后继续按摘要去读 `.codeauto/compacted/...`，只要用户已经完成项目目录改名，读取就能命中新文件。

### 4.5 检查点

`GitCheckpointService` 使用两个引用：

- 写入引用：`refs/agentcode/checkpoints`
- 旧引用：`refs/codeauto/checkpoints`

创建：

1. 父提交先取新引用尖端。
2. 新引用不存在时，再取旧引用尖端。
3. 新检查点只更新新引用。
4. 提交说明改为 `agentcode: checkpoint before turn ...`。

列出：

1. 分别读取两个引用上的 `git log`。
2. 按提交哈希去重。
3. 按提交时间从新到旧合并。
4. 某一个引用不存在时，忽略该引用，不把整个列表失败掉。

恢复仍按哈希检出，不要求哈希必须来自新引用。因此旧检查点只要出现在合并列表里，就能恢复。

```mermaid
flowchart TD
  create[创建检查点] --> parent{新引用存在?}
  parent -->|是| useNew[父提交取新引用尖端]
  parent -->|否| oldParent{旧引用存在?}
  oldParent -->|是| useOld[父提交取旧引用尖端]
  oldParent -->|否| noParent[不设父提交]
  useNew --> write[只更新 refs/agentcode/checkpoints]
  useOld --> write
  noParent --> write

  list[列出检查点] --> merge[合并两个引用的提交并按哈希去重]
  merge --> show[按时间列出]
```

### 4.6 Worktree 分支

`GitWorktreeService.create`：

- 未指定分支时，默认 `agentcode/session-<id>`
- 指定分支若无 `agentcode/` 前缀，补上该前缀
- 不再自动补 `codeauto/`

打开已有会话工作区时，继续使用会话里保存的分支名和路径，不要求必须是新前缀。

删除和失败回滚时，`agentcode/`、`agentcode/session-`、`codeauto/`、`codeauto/session-` 都视为本产品管理的分支。其它前缀仍拒绝删除。这样旧隔离工作区在会话目录改名后还能清理。

用户把 `~/.codeauto` 改名为 `~/.agentcode` 之后，Worktree 管理根目录变为 `~/.agentcode/worktrees`。程序不从 `~/.codeauto/worktrees` 继续登记或打开隔离工作区。

### 4.7 三端展示和失败文案

| 场景 | 行为 |
| --- | --- |
| CLI 启动 | 若有旧名字提示，先写到标准错误，再进入交互 |
| 无头启动 | 提示写到标准错误；标准输出仍只有任务结果 |
| TUI 启动 | 首屏或状态区显示一次，不每轮重复 |
| Web 启动 | 启动终端打印一次。`GET /api/state` 增加 `legacyNameNotice` 字段。页面在现有 `refresh()` 里读取该字段，在顶部连接状态附近显示一次可关闭提示。字段为空则不显示 |
| 缺 `baseUrl` / `authToken` | 保持原来的失败关闭，文案改为中文，并写出 `AGENTCODE_BASE_URL`、`AGENTCODE_AUTH_TOKEN` 或 `~/.agentcode/settings.json` |
| `--resume` 找不到会话 | CLI / TUI / Web / 无头都指出会话保存在 `~/.agentcode` |
| `--mock` | 不因缺 Key 拒绝启动 |

`CliSession.resumeOrFork` 的找不到会话文案按上表修改。Web 恢复失败走同一套会话存储，提示语义保持一致。

### 4.8 仓库内其它改名

- `bin/codeauto`、`bin/codeauto.bat` 改为 `bin/agentcode`、`bin/agentcode.bat`，JAR 名改为 `agentcode-0.1.0-SNAPSHOT-shaded.jar`
- `bin/package-release.ps1` 的 JAR、应用名、主类、vendor 全部改名
- `.gitignore` 增加 `.agentcode/` 对应忽略项和 `.agentcode-test/`，同时保留旧 `.codeauto/`、`.codeauto-test/` 忽略项
- 本仓库 `.codeauto/skills` 迁到 `.agentcode/skills`
- 文档、`AGENTS.md`、`CLAUDE.md`、`.cursor/rules` 替换产品名、命令名和路径名
- `instruction/codeauto-detailed.md` 改名为 `instruction/agentcode-detailed.md`，并更新 README 链接
- Web 与 `instruction/index.html` 的 GitHub 链接改为 `https://github.com/yuanjkkang/AgentCode`
- `CHANGELOG.md` 记录更名和旧名字停用
- MCP `clientInfo.name` 改为 `agentcode`
- Web 本地存储键名、分支输入前缀改为 `agentcode`

历史设计文档只替换名称，不改原结论。

## 5. 失败策略

| 失败 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- |
| 仍在使用旧命令 | 操作系统报找不到命令 | 进程不启动 |
| 只有旧环境变量或旧 settings | 按未配置处理；真正调模型时中文提示新变量和新路径 | 启动可继续，模型调用失败 |
| 旧目录仍在 | 启动提示一次，运行时不读旧目录 | 继续 |
| 旧名字检测扫目录失败 | 不提示，继续启动 | 继续 |
| `--resume` 的会话只在旧用户目录 | 找不到会话，并指出新目录 | 不恢复该会话 |
| 旧摘要路径且项目旧目录已改名 | 映射到新目录后读取 | 继续 |
| 旧摘要路径且项目旧目录仍在 | 按路径受保护处理 | 本轮继续，工具返回错误 |
| 映射后的路径逃出工作区 | 按现有越界失败关闭 | 本轮继续，工具返回错误 |
| 旧检查点引用损坏 | 忽略该引用，仍列出新引用 | 继续 |
| 新检查点写入失败 | 保持现状：只记日志，不阻断本轮 | 继续 |

## 6. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| CLI / TUI / Web / 无头 | 启动命令、帮助、恢复提示、缺 Key 文案、旧名字提示 |
| `RuntimeAssembler` | 继续作为装配入口，不新增第二套启动器 |
| `SessionStore`、权限、Todo、记忆、MCP 管理 | 全部改为新的 `homeDir()` / `projectDir()` |
| `WorkspaceFileAccess`、`ReadFileTool` | 通过 `LegacyProjectPath` 映射旧相对路径和绝对路径 |
| `CheckpointTool` | 继续调用 `GitCheckpointService`，列表自然合并旧检查点 |
| 测试 | 包名、系统属性、临时目录、项目夹具路径全部改名 |
| 外部 MCP Server | 看到的客户端名称变为 `agentcode` |
| 使用者脚本 | 必须改用 `agentcode` 和 `AGENTCODE_*` |

## 7. 实现顺序

1. 迁移 Java 包和主类名，更新 `pom.xml`，保证测试代码能编译。
2. 改 `RuntimeConfig`、`ConfigLoader`、项目目录常量和忽略文件名，替换生产代码中的手写 `.codeauto`。
3. 加入 `LegacyNameNotice` 和 `LegacyProjectPath`，接到三端启动和文件读取。
4. 改检查点引用和 Worktree 前缀。
5. 改缺 Key、恢复失败和界面文案。
6. 改启动脚本、发布脚本、`.gitignore`、仓库 Skills 目录和文档。
7. 更新测试夹具并跑全量测试。

前一步未完成时，不开始后一步的行为验收。

## 8. 测试方案

新增或调整的测试至少覆盖：

| 编号 | 场景 | 主要落点 |
| --- | --- | --- |
| T1 | `RuntimeConfig.homeDir()` 只认 `agentcode.home` / `AGENTCODE_HOME` / `~/.agentcode` | `RuntimeConfig` |
| T2 | 只设置 `CODEAUTO_AUTH_TOKEN` 时，配置中的 Key 为空 | `ConfigLoader` |
| T3 | 只存在 `.codeautoignore` 时，忽略规则不生效 | `PathRuleService` |
| T3b | 搜索和列目录不会返回残留 `.codeauto/settings.json` 或新目录 `.agentcode/settings.json` 的内容 | `PathRuleService`、`GrepFilesTool` |
| T4 | 只存在 `.codeauto/mcp.json` 或 `hooks.json` 时，MCP / Hooks 不加载 | `McpService`、`HookService` |
| T5 | 发现旧目录或 `CODEAUTO_*` 时，提示包含旧名字且不含 Token | `LegacyNameNotice` |
| T6 | 项目 `.codeauto` 已改名为 `.agentcode` 后，读取 `.codeauto/compacted/x.md` 或对应绝对路径能打开新文件 | `WorkspaceFileAccess`、`ReadFileTool` |
| T7 | 项目 `.codeauto` 仍在时，不把旧路径映射到新目录 | `LegacyProjectPath` |
| T8 | 只有旧检查点引用时能列出；写入新检查点后旧检查点仍在列表中 | `GitCheckpointService` |
| T9 | 新建 Worktree 分支前缀为 `agentcode/`；`codeauto/` 旧分支仍允许删除 | `GitWorktreeService` |
| T10 | `--resume` 找不到会话时，错误信息包含 `~/.agentcode` | `CliSession` / 无头 |
| T11 | 无头启动若有旧名字提示，标准输出不含该提示 | `HeadlessRunner` |
| T12 | 全量 `mvn test` 通过 | 全部测试 |

手工验收按产品设计第 5 节执行。技术设计确认前不开始实现，也不做这些验收。

## 9. 评审记录

- 0.1：根据已确认的产品设计 1.0 写出初稿。
- 0.2：补上残留 `.codeauto` 仍须排除搜索、路径映射收口到 `WorkspaceFileAccess`、绝对路径映射、Web 执行工作区检测和旧 Worktree 管理根目录。
- 0.3：明确 `LegacyProjectPath` 放在 `fs`，由 `WorkspaceFileAccess` 调用；旧目录仍在时按受保护处理；回滚也承认新旧分支前缀。
- 0.4：Web 页面通过 `GET /api/state` 的 `legacyNameNotice` 字段展示停用提示。
- 1.0：使用者确认，标为正式稿。
