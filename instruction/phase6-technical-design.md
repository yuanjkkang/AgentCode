# AgentCode 第六期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.6 |
| 日期 | 2026-12-26 |
| 对应产品设计 | [phase6-design.md](phase6-design.md)（0.3 正式稿） |
| 对应计划条目 | P5-01、P5-02、P6-02 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web、无头、对外 MCP |
| 读者 | 实现、评审、测试 |

本文把第六期产品设计落成可实现的技术方案。产品规则以 `phase6-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。技术设计确认前不得改业务代码。

## 1. 背景与目标

第五期已经让三端失败后能继续，也能换模型。当前缺口是：

1. Web 评估页能看工具成功率和压缩次数，但 `AgentLoop` 不读这些数字。连续失败或反复压缩后，下一轮提示和界面都不改变。
2. `InstructionLoader.systemPrompt` 每一步都会注入 Bullet，并立刻记一次注入。`ReflectionService.reflectIfNeeded` 只返回反思条目，不返回计数变化。界面无法顺着一轮对上注入、引用和计数。
3. `McpCommand` 只有 `list`、`add`、`login`、`logout`、`remove`。没有 `serve`。`ConsolePermissionPrompt` 在没有控制台时会自动允许改文件，不能给对外 MCP 复用。

技术目标：

1. 按当前会话累计连续工具失败和自动压缩。达到阈值后，空闲界面先展示原因，下一轮把同样要求写入系统提示。不改模式，不跳过审批。
2. 每轮记下实际注入的 Bullet、回答中的 `[bullet:<id>]` 引用，以及该轮反思改动的 helpful / harmful。Web 评估页和 CLI / TUI `/experience` 展示最近一轮已完成任务。
3. 增加 `agentcode mcp serve`。标准输入输出暴露只读工具。隐藏的写文件和跑命令只认已保存允许规则；没有规则就拒绝，不弹审批，也不沿用无控制台自动允许。

非目标：重做评估图表、用户可调阈值、无头经验链、无头回合后反思、对外 MCP 转调其他服务器、远程 HTTP MCP、IDE 插件、清理 `CODEAUTO_HOME` 提示。

## 2. 设计约束

1. 复用现有分层。策略判定和经验链记录放在领域服务。三端只展示。`AgentLoop` 不判断当前是 CLI、TUI 还是 Web。
2. 新增 `evaluation` 包，负责会话策略信号、提示文案和落盘。经验链放入现有 `reflection` 包。对外 MCP 服务器放入现有 `mcp` 包。不为单个工具新建包。
3. 策略要求必须进入 `SystemPromptAssembler` 产出的系统提示。只改界面文案不算完成。
4. 缺省失败关闭。`mcp serve` 不得注入 `ConsolePermissionPrompt`，也不得把模式设成 `EDIT_TURN` 或 `READONLY`。`mcp serve` 自行装配工具和失败关闭提示，不复用交互 `RuntimeAssembler` 里带控制台提示的权限对象。
5. 写文件仍走 `FileReviewService` 管道。已保存允许规则时，对外 MCP 跳过交互 Diff 确认，落盘前仍复核磁盘。
6. 对外 `run_command` 不能沿用交互 `ASK` 模式下“非高风险命令可不审批”的规则。没有已保存允许规则时一律拒绝。拦截点必须在现有 `authorizeCommand` 之前，不能只替换审批提示。
7. 旧公共构造器和方法尽量保留。新能力通过重载或 `withXxx` 增加。`ToolContext.withXxx` 必须拷贝全部字段。
8. 领域封闭判别值用枚举。策略种类、经验链空栏和 MCP 工具暴露级别先收成枚举，界面再写出中文。
9. 外部进程和 stdio 读取遵守现有超时与工作目录约束。`mcp serve` 的工作目录必须是解析后的项目目录。
10. 密钥、Token、评估原文不进入对外 MCP 返回，不进入测试断言原文。
11. 注释一律中文。
12. 实现顺序：先 P5-01，再 P5-02，最后 P6-02。
13. 生产路径调用模型必须使用带可见工具列表的三参 `ModelAdapter.next`。
14. 不引入新的 HTTP 框架或 MCP SDK。stdio JSON-RPC 复用现有 Jackson。
15. 生产路径凡写入系统提示的入口都要带上本轮策略，包括会话初始提示和 `AgentLoop` 每步刷新。

### 2.1 命名约定

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 策略状态 | `SessionStrategy*` | `SessionStrategyState`、`SessionStrategyStore` |
| 策略种类 | `StrategyKind` | `CHECK_BEFORE_EDIT`、`NARROW_TASK`、`FAILURE_RECOVERED` |
| 策略文案 | `StrategyNotice` | `reason` + `nextStep` + `promptRequirement` |
| 经验链 | `Experience*` | `ExperienceChain`、`ExperienceRecorder` |
| 对外 MCP | `McpServe*` | `McpServeServer`、`McpServeLaunch` |
| 工具暴露 | `McpServeExposure` | `LISTED_READ`、`SAVED_PERMISSION`、`ALWAYS_DENY` |
| 斜杠命令 | `/experience` | 查看最近一轮已完成经验链 |
| 禁止 | 在工具或界面里各自累计失败次数 | 计数只走 `SessionStrategyState` |

### 2.2 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 评估数字 | Web `/api/evaluation` 只展示 | 会话策略状态读取同一会话的工具结果和自动压缩 |
| 系统提示 | `InstructionLoader` 不接收策略；CLI / TUI / Web 还会各自写初始提示 | `SystemPromptAssembler` 追加本轮策略要求；所有生产写入点改走带策略的组装 |
| 连续失败 | 无跨轮计数 | 主循环每个工具结果更新计数；一次成功清零 |
| 自动压缩 | Web `Conversation.compactions` 会在加载摘要消息和 `onAutoCompact` 时增加，不能当策略计数 | 策略使用独立的 `autoCompactCount`；只把真正的自动压缩计入；手动压缩不计入 |
| Bullet 注入 | 每步 `systemPrompt` 都 `recordPromptUsage` | 经验链只在本轮第一次组装提示时记下注入列表 |
| 反思返回值 | 只返回反思 `MemoryEntry` | 增加带计数变化的结果；旧方法保持可用 |
| 经验查看 | Web 评估页列出反思和 Bullet，对不上单轮 | 评估页增加经验链；CLI / TUI 增加 `/experience` |
| MCP | 只做客户端 | 增加 `mcp serve` stdio 服务器 |
| 无控制台审批 | `ConsolePermissionPrompt` 自动允许改文件 | `mcp serve` 使用只认已保存规则的提示，缺规则即拒绝 |

## 3. 总体结构

```mermaid
flowchart TD
  ui[CLI TUI Web 无头] --> loop[AgentLoop]
  loop --> tools[主循环工具结果]
  loop --> compact[自动压缩]
  tools --> strategy[SessionStrategyState]
  compact --> strategy
  strategy --> store[SessionStrategyStore]
  strategy --> prompt[SystemPromptAssembler]
  prompt --> loop
  strategy --> ui
  loop --> recorder[ExperienceRecorder]
  recorder --> chainStore[ExperienceChainStore]
  chainStore --> ui
  ext[外部 Agent] --> serve[McpServeServer]
  serve --> registry[ToolRegistry]
  registry --> perm[已保存权限或失败关闭]
```

策略状态按会话保存。提示组装器只读取“下一轮是否生效”的快照，不自己累计。经验链在本轮结束后落盘。`mcp serve` 不启动对话循环，也不创建交互会话。

## 4. P5-01 评估影响下一轮

### 4.1 计数规则

`SessionStrategyState` 绑定一个 `sessionId`。

连续工具失败：

1. 只统计主循环工具结果，按发生顺序。`explore` 只看主循环里这次 `explore` 自己成功或失败，不把子循环内部失败算进来。
2. `ToolResult.ok()==false` 计为失败，包括权限拒绝、审查拒绝和 Hooks 拒绝。产品可后补项“权限拒绝是否计入”本期按计入处理，因为循环只看到失败结果。
3. 一次成功立即把连续失败次数清零。
4. 本轮没有任何工具结果时，计数保持不变。
5. 取消导致没有写出工具结果时，不补记失败。
6. 不跨会话。`/new`、Web 新建对话、无头新会话都从 0 开始。`--resume` 读回该会话已保存计数。`/fork` 视为新会话，不复制策略状态。

自动压缩：

1. 只在 `AgentLoop.compactIfNeeded` 真正完成摘要压缩并通知 `onAutoCompact` 时加一。
2. 用户手动 `/compact` 不计入。策略计数不读取、不回写 Web `Conversation.compactions`。
3. 达到 2 次后，压缩提示保持到该会话结束。某一轮没有再次压缩，也不清除。
4. `--resume` 保留计数和提示。新会话清除。

触发：

- 连续失败次数 `>= 2`：下一轮启用 `CHECK_BEFORE_EDIT`。
- 自动压缩次数 `>= 2`：从触发后的下一轮开始启用 `NARROW_TASK`。触发当轮若压缩发生在本轮开头，本轮提示还不改；本轮结束后空闲界面开始提示。
- 两条同时成立时，两条原因都展示，两条要求都写入提示。
- 新会话或尚无工具结果、且自动压缩不足 2 次时，不展示空原因。

恢复：

- `CHECK_BEFORE_EDIT` 只在连续失败仍 `>= 2` 时对下一轮生效。
- 出现一次工具成功后，当前空闲不再提示“下一轮将先核对”。再下一轮开始时展示 `FAILURE_RECOVERED`，该轮提示不再写入核对要求。恢复说明只展示一次。
- `NARROW_TASK` 不因工具成功或未再压缩而恢复。

### 4.2 落盘

`SessionStrategyStore` 把状态写到与 `SessionStore` 会话 jsonl 同一目录下的 `<sessionId>.strategy.json`。字段：

- `consecutiveToolFailures`
- `autoCompactCount`
- `failureStrategyActive`
- `compactStrategyActive`
- `pendingRecoveryNotice`
- `lastIdleNotice`
- `lastTurnNotice`

写入失败只记警告，本轮继续；内存状态仍更新。读失败视为新会话空状态，不阻断启动。

Web 刷新后通过会话状态接口读回 `lastIdleNotice` 和 `lastTurnNotice`，避免原因只闪过一次。

### 4.3 提示与文案

`StrategyNotice` 由 `SessionStrategyState.noticeForIdle()` 和 `noticeForTurnStart()` 生成。三端和无头共用，不各自拼句子。

| 种类 | 用户看见 | 写入本轮提示 |
| --- | --- | --- |
| `CHECK_BEFORE_EDIT` | 当前会话连续工具失败。下一轮将先核对相关文件和最近命令输出，再改文件或重跑命令。 | 当前会话最近连续工具失败。先核对相关文件和最近命令输出，再改文件或重跑命令。不要跳过现有模式和审批。 |
| `NARROW_TASK` | 本会话已多次自动压缩。建议收窄任务后再继续。 | 本会话自动压缩已较频繁。建议收窄当前任务，先完成更小的目标。 |
| `FAILURE_RECOVERED` | 失败策略已恢复。可按原来方式继续。 | 不写入核对要求 |

`SystemPromptAssembler.assemble` 增加重载，接收当前会话本轮策略快照。旧的两参 `assemble` 保持第五期行为，不追加策略。有要求时，在 `</system-reminder>` 前追加：

```text
## Next-turn strategy
<promptRequirement>
```

没有策略时不追加空节。`AgentLoop.refreshSystemPrompt` 每步都重新组装，因此本轮内提示保持同一策略；计数变化只影响下一轮。

`AgentLoop` 增加 `setSessionStrategyState`。未注入时保持第五期行为。注入后，`refreshSystemPrompt` 调用带策略的 `assemble` 重载。主循环在每个工具结果后调用 `recordToolResult(ok)`，在自动压缩后调用 `recordAutoCompact()`。手动压缩路径不调用后者。

生产路径初始提示也必须带上同一快照：

- `CliSession` 写初始系统提示
- `TuiApp.systemPrompt` 及 `/new`、`/resume`、重建循环时的写入
- Web 创建会话、恢复会话、分叉后的系统提示
- 无头 `CliSession` 初始提示

这些入口不得继续只调两参 `assemble` 或直接 `InstructionLoader.systemPrompt`。`CliSession` 构造时还不知道是否即将 `--resume`，因此恢复或分叉完成后必须按当前会话策略重写系统提示。

### 4.4 三端接线

```mermaid
sequenceDiagram
  participant User as 用户
  participant UI as 交互端
  participant State as SessionStrategyState
  participant Loop as AgentLoop
  participant Prompt as SystemPromptAssembler

  Loop->>State: 记录工具失败或自动压缩
  State-->>UI: 空闲 noticeForIdle
  UI-->>User: 展示下一轮策略将改变
  User->>UI: 发送下一轮
  UI->>State: noticeForTurnStart
  UI-->>User: 再次展示原因
  UI->>Loop: runTurn
  Loop->>Prompt: 组装含策略要求的系统提示
  Loop->>State: 本轮工具结果更新计数
```

CLI：

- 回到输入前，若有空闲说明，先打印。
- 本轮开始时再打印本轮说明。
- `/resume` 和启动 `--resume` 后加载该会话策略，并按状态显示空闲说明。
- `/new` 换新状态。
- 无头保存会话时同时保存策略状态。

TUI：

- 状态区显示空闲说明。
- 进度区在本轮开始时显示本轮说明。
- `/new` 与 `/resume` 规则同 CLI。恢复会话时加载该会话策略。

Web：

- `sessionJson` 增加 `strategyIdleNotice`、`strategyTurnNotice`。
- 会话状态区显示空闲说明；对话区在本轮开始时写入本轮说明。
- 刷新或重新打开已有会话时加载该会话策略，仍从会话状态读回，不依赖当时的一条事件。

无头：

- 单次 `-p` 没有下一轮，不向标准错误写策略说明，但本轮仍更新并保存计数，供后续 `--resume` 使用。
- `--resume` 后的下一轮应用策略，原因写到标准错误。
- 无头仍不跑回合后反思。

策略不改变 `ModeController`，不自动批准写入或命令，不跳过 Diff。

### 4.5 验收辅助

制造连续失败时，可用必然失败的工具调用，例如读取不存在的路径。制造自动压缩时，可临时缩小 `--context-window`，或准备足够长的会话。测试里直接构造 `SessionStrategyState`，不必真的把窗口打满。

## 5. P5-02 经验引用可追踪

### 5.1 记录范围

`ExperienceRecorder` 只记录一轮已完成任务。本轮进行中查看时，返回上一轮已完成记录，并标明本轮尚未结束。

注入：

1. 以本轮提示实际写入的 Bullet 为准。`SystemPromptAssembler` 的带策略重载同时返回提示文本和本次实际写入的 Bullet 列表。`AgentLoop` 每次刷新都把这份列表交给 `ExperienceRecorder` 并入本轮注入记录，不得再单独选一次。本轮开始时先记下首次列表；后续刷新若写入了新的 Bullet，并入同一轮注入栏。各端不自己猜注入时机。无头不注入 `ExperienceRecorder`。
2. `InstructionLoader` 增加返回本次选中 Bullet 的组装方法。现有 `systemPrompt` 仍可继续 `recordPromptUsage`，避免改变检索计数。
3. 经验链记下 `bulletId` 和 `title`。没有注入时，注入栏写“无”。
4. 仓库里还没有任何 Bullet 时，注入栏写“无”。验收前需先准备至少一条 Bullet。

引用：

1. 只扫描本轮助手文本，包括 `AssistantMessage`、`AssistantProgressMessage` 和带文本的工具调用前言。`AgentLoop` 在写入这些文本后通知记录器累积，不依赖自动压缩后的消息下标，各端也不再自己扫一遍消息。
2. 匹配现有 `[bullet:<id>]`，规则与 `ReflectionService` 相同。
3. 引用了本轮未注入的编号，单独标成“引用了未注入条目”。
4. 只注入未引用时，引用栏写“无”，并写明未引用。不把注入列表当成已经引用。

计数：

1. 交互三端在现有 `reflectIfNeeded` 之后记录。无头不跑反思，因此无头不写经验链。
2. `ReflectionService` 增加 `reflectTurn(...)`，返回本轮是否反思、被改计数的 Bullet、方向，以及变化后的 helpful / harmful。
3. 旧 `reflectIfNeeded` 继续返回 `Optional<MemoryEntry>`，内部改走 `reflectTurn`。
4. 本轮没有反思时，计数栏写“无”，并写明本轮未改计数。

### 5.2 落盘与查看

`ExperienceChainStore` 把最近一轮已完成经验链写到与会话 jsonl 同一目录下的 `<sessionId>.experience.json`。只保留最近一轮，不在本期做历史列表。无论本轮是否触发反思，交互三端在回合结束后都要落盘经验链。

查看：

- Web：`GET /api/evaluation` 在现有字段外增加 `experienceChain`。经验链只跟当前会话，项目范围评估不合并多会话经验链。评估页在现有图表下方展示，不重做图表。
- CLI / TUI：`/experience` 打印同一份文本。`SlashCommandCatalog` 和 `/help` 列出该命令。
- 还没有完成过一轮：提示先完成一轮任务。
- 本轮进行中：展示上一轮，并说明本轮尚未结束。

`ExperienceChain.format()` 输出固定栏目：注入、引用、计数变化。空栏写“无”。

```mermaid
sequenceDiagram
  participant Loop as AgentLoop
  participant Prompt as SystemPromptAssembler
  participant Rec as ExperienceRecorder
  participant Reflect as ReflectionService
  participant UI as CLI TUI Web

  Loop->>Prompt: 本轮组装提示
  Prompt-->>Loop: 提示文本和实际注入的 Bullet
  Loop->>Rec: 并入本轮实际注入列表
  Loop->>Loop: 模型回复或调用工具
  Loop->>Rec: 累积本轮助手文本中的引用
  UI->>Reflect: 回合后反思
  Reflect->>Rec: 返回计数变化
  Rec->>Rec: 落盘最近一轮经验链
  UI->>Rec: /experience 或评估页读取
```

### 5.3 调用方

- CLI `ConsoleAgentListener`、TUI 回合结束、Web 回合结束：反思之后写入经验链。
- 无头：不写经验链，不新增输出格式。
- `InstructionLoader` 选择逻辑保持不变，只把已选列表暴露给记录器。

## 6. P6-02 对外 MCP Server

### 6.1 启动

`McpCommand` 增加子命令 `serve`。`agentcode mcp --help` 能看到 `serve`。现有子命令保持现状。

`McpServeLaunch` 解析工作目录：

1. `mcp serve --cwd <dir>`
2. 否则使用进程启动时的 `--cwd`
3. 否则使用当前目录

目录不存在或不是目录时，启动失败，说明原因，不进入等待。标准输出只写 MCP 帧；诊断写到标准错误。

`mcp serve` 不装配模型，不打开 CLI、TUI 或 Web，不创建交互会话，不改用户配置。自行创建 `WorkspaceServices`、`DefaultTools` 和失败关闭提示，不调用会注入 `ConsolePermissionPrompt` 的交互装配。标准输入关闭后进程退出 0。进程结束即停止服务。

### 6.2 协议

- JSON-RPC 2.0
- `initialize` 返回 `protocolVersion` `2024-11-05`，能力只声明 `tools`
- 支持 `notifications/initialized`、`tools/list`、`tools/call`、`ping`
- 不实现 `resources/*`、`prompts/*`，也不转调其他 MCP 服务器
- 帧格式同时接受 `Content-Length` 和 newline JSON；响应使用与请求相同的帧格式
- 未知方法返回明确错误，不中断进程

### 6.3 工具暴露

`McpServeExposure`：

| 级别 | 工具 | `tools/list` | `tools/call` |
| --- | --- | --- | --- |
| `LISTED_READ` | `list_files`、`grep_files`、`glob_files`、`read_file`、`git_status`、`git_diff`、`git_log` | 列出 | 按现有只读工具执行 |
| `SAVED_PERMISSION` | `write_file`、`edit_file`、`patch_file`、`modify_file`、`run_command` | 不列出 | 只认已保存允许规则 |
| `ALWAYS_DENY` | 其余内置工具，以及全部 `mcp_*` 动态工具 | 不列出 | 拒绝，并提示到交互会话完成 |

`tools/list` 只返回 `LISTED_READ`。隐藏工具仍可被 `tools/call` 点名，避免外部靠“列表里没有”绕过拒绝说明。

只读执行：

- 复用 `DefaultTools` 与现有 `ToolContext`
- 继续走忽略规则、敏感文件拒绝和路径边界
- `.env` 等敏感文件仍拒绝
- `.agentcode` 下的配置、Token、MCP 和评估文件仍按受保护路径拒绝
- 需要本次授权才能读取的敏感配置，对外一律拒绝，不弹询问
- 图片读取沿用现有 `read_file` 行为；对外图片协议说明本期可后补

写文件和改文件：

1. 模式固定为 `ASK`，不用 `READONLY`，否则已保存允许规则也会被模式直接拒绝。
2. 不用 `EDIT_TURN`，避免本轮自动允许编辑。
3. `PermissionPrompt` 使用放在 `permissions` 包的 `SavedRuleOrDenyPrompt`：`PermissionManager` 若已因保存规则放行，不会问到它；一旦需要询问，立即拒绝，不读控制台。`mcp` 包不依赖 `cli` 里的无头私有提示类。
4. 已保存允许规则命中后，注入跳过交互确认的审查提示，落盘前仍复核磁盘。
5. 没有允许规则时拒绝，文件保持原样。返回原因和下一步：到交互会话中修改，或先保存允许规则。

跑命令：

1. 使用放在 `permissions` 包的失败关闭 `CommandApprovalPrompt`。
2. 只有已保存允许规则命中时才放行。`PermissionManager` 增加只读查询，判断当前命令是否已有保存的允许规则，匹配逻辑不在 `mcp` 包再写一套。`McpServeServer` 在调用 `RunCommandTool` 之前先做这次查询；未命中直接拒绝，不得进入 `authorizeCommand` 里“非高风险命令可直接执行”的分支。
3. 已保存命令允许后，网络和外部路径仍按现有沙箱规则。`mcp serve` 的会话网络授权从空集开始，未授权不放开。需要询问时拒绝。
4. 不沿用无控制台时的任何自动允许。

一律拒绝的调用返回原因和下一步，不执行工具。

```mermaid
flowchart TD
  callNode[tools/call] --> listed{是否只读列出工具?}
  listed -->|是| readExec[按现有只读规则执行]
  listed -->|否| gated{是否写文件或跑命令?}
  gated -->|否| denyAlways[一律拒绝并说明下一步]
  gated -->|是| saved{已保存允许规则?}
  saved -->|否| denyPerm[拒绝 不弹审批 文件和仓库不变]
  saved -->|是| runSaved[执行 写文件仍复核磁盘]
```

### 6.4 安全

- 不返回密钥、Token、评估原文
- 不把对话循环、会话切换和模型配置暴露成工具
- 不因 `mcp serve` 改写已有交互会话
- 测试和示例只用占位符

## 7. 失败策略

| 情况 | 处理 |
| --- | --- |
| 策略状态落盘失败 | 警告，内存状态继续，本轮不中断 |
| 策略状态读取失败 | 视为空状态，不展示策略 |
| 经验链落盘失败 | 警告，本轮结果仍返回给用户；查看时若无文件，按尚未完成一轮处理 |
| 还没有完成过一轮就 `/experience` | 提示先完成一轮任务 |
| 本轮尚未结束就查看 | 展示上一轮，并说明本轮尚未结束 |
| `mcp serve` 目录无效 | 启动失败，不进入等待 |
| 对外只读工具读到敏感或忽略路径 | 与交互会话相同的拒绝说明 |
| 对外写操作没有已保存允许规则 | 拒绝，不弹审批，文件不变 |
| 对外调用一律拒绝类工具 | 拒绝，提示到交互会话完成 |
| 对外 MCP 帧无法解析 | 返回错误，进程继续等待下一帧 |
| 说明或返回中出现密钥 | 按现有隐藏规则处理，不回传完整密钥 |

## 8. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| `AgentLoop` | 注入策略状态和经验记录器；工具结果和自动压缩后更新计数；刷新提示时带上本轮策略；累积本轮助手文本 |
| `SystemPromptAssembler` | 增加带策略快照的组装重载，并返回本次实际注入的 Bullet；旧两参方法保持第五期行为 |
| `CliSession` / `TuiApp` / Web 初始提示 | 改走带策略的组装，不再漏掉会话开头的系统提示 |
| `InstructionLoader` | 暴露本轮可选 Bullet 列表；选择规则不变 |
| `ReflectionService` | 增加返回计数变化的 `reflectTurn`；旧方法保持 |
| CLI / TUI / Web | 空闲和本轮展示策略；`/experience`；Web 评估页经验链；会话状态带回策略说明 |
| `HeadlessRunner` | `--resume` 后写策略原因到标准错误；继续不跑反思、不写经验链 |
| `SlashCommandCatalog` / `CliCommands` / `TuiCommands` | 增加 `/experience` |
| `McpCommand` | 增加 `serve` |
| `PermissionManager` | 不改交互 `authorizeCommand` 语义；新增只读查询供 `mcp serve` 判断命令是否已有保存的允许规则 |
| `ConsolePermissionPrompt` | 不传 `serve` 时行为不变 |
| `RuntimeAssembler` | 交互装配保持现状；`mcp serve` 不走这条会带控制台提示的装配 |
| 现有评估页 | 保留原图表，只追加经验链 |
| 测试 | 补策略计数、提示注入、经验链空栏、MCP 只读成功和写拒绝 |

## 9. 实现顺序

1. 确认技术设计已标成正式稿。
2. P5-01：`SessionStrategyState`、落盘、提示注入、三端空闲和本轮展示、无头 `--resume`。
3. P5-01 测试和产品设计第 7 节前 4 条验收。
4. P5-02：注入快照、引用扫描、`reflectTurn`、经验链落盘、评估页和 `/experience`。
5. P5-02 测试和产品设计第 7 节第 5 到 7 条验收。
6. P6-02：`mcp serve`、只读列表、隐藏写调用失败关闭、敏感文件拒绝。
7. P6-02 测试和产品设计第 7 节第 8 到 10 条验收。
8. 全量 `mvn clean test`。更新产品计划。检查两份项目 Skill 是否要吸收“策略进入提示、经验链按轮记录、对外 MCP 失败关闭”。

## 10. 测试与验收

测试通过公共接口验证行为：

1. 连续 2 次工具失败后，空闲说明和下一轮提示都出现核对要求；一次成功后，再下一轮出现已恢复，且提示不再带核对要求。
2. 自动压缩 2 次后出现收窄任务说明；手动 `/compact` 不增加该计数；新会话后说明消失；`--resume` 后说明仍在。
3. 策略生效期间，模式切换、审批和 Diff 仍按原规则出现。
4. 系统提示在策略生效时包含 `Next-turn strategy`，未生效时不含该节。CLI、TUI、Web 的初始提示和循环刷新后的提示都要满足这一条。
5. 准备一条 Bullet 并完成一轮后，经验链能列出注入；引用能对上编号；未引用或未反思时对应栏为“无”。
6. 本轮进行中读取经验链时，返回上一轮并标明尚未结束。
7. `/help` 含 `/experience`。
8. `mcp serve` 的 `tools/list` 只有 7 个只读工具；`read_file` 能读允许范围内的文件；`.env` 被拒绝。
9. 没有已保存允许规则时，`write_file` 和非高风险 `run_command` 都被拒绝，目标文件和仓库不变。
10. `mcp serve` 不使用 `ConsolePermissionPrompt`；无控制台时改文件也不会被自动允许。
11. 无效 `--cwd` 时 `mcp serve` 失败且不进入等待。
12. 对外返回和示例不含完整测试密钥。

手工验收按产品设计第 7 节，先 P5-01，再 P5-02，最后 P6-02。

## 11. 维护记录

- 2026-12-26：建立第六期技术设计草案 0.1。范围包括会话策略、经验链和对外 MCP Server。
- 2026-12-26：按架构评审修订 0.2。补齐生产提示写入点、独立压缩计数、恢复会话加载、回合内引用累积，以及对外命令必须先有已保存允许规则、serve 自行装配失败关闭提示。
- 2026-12-26：复评后修订 0.3。写清对外命令在 `authorizeCommand` 之前拦截、恢复后重写系统提示、经验链无论是否反思都落盘，以及记录器和落盘目录的责任边界。
- 2026-12-26：再评后修订 0.4。对外命令的已保存允许规则改由 `PermissionManager` 只读查询，避免 MCP 层复制匹配逻辑。
- 2026-12-26：再评后修订 0.5。经验链使用本轮首次组装实际写入的 Bullet 列表，不再二次选择。
- 2026-12-26：再评后修订 0.6。本轮后续刷新若写入新的 Bullet，经验链按实际写入并入注入列表。
- 2026-12-26：确认第六期技术设计 0.6 为正式稿，开始按实现顺序做 P5-01。
