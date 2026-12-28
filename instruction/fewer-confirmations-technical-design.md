# AgentCode 减少确认打断技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.2 |
| 日期 | 2026-12-28 |
| 对应产品设计 | [fewer-confirmations-design.md](fewer-confirmations-design.md)（0.3 正式稿） |
| 对应计划条目 | 日常可用的后续改进，不占用第七期功能条目 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web、无头和对外 MCP 的失败关闭边界 |
| 读者 | 实现、评审、测试 |

本文把已确认的产品设计落成可实现的技术方案。产品规则以 `fewer-confirmations-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。

本期取代第二期正式稿里这些接线：改前询问下写文件先问路径再确认 Diff；危险命令先询问再进沙箱；本轮允许编辑仍确认每一次 Diff。计划和只读、忽略规则、敏感文件、网络默认关闭、工作区外路径授权、无头和对外 MCP 的失败关闭，都保持现状。

## 1. 背景与目标

当前确认太密，根因在三处接线：

1. `PermissionManager.authorizeCommand` 把“外壳是 `sh`/`bash`/`node`/`python`”直接判成危险命令。改前询问下，只要命令被收成 `sh -c`，`needsCommandApproval` 就为真，每次都弹合并确认。
2. `CommandApprovalPrompt` 只返回“允许或拒绝”。允许之后 `rememberCommandDecision` 只在三端旧 `PermissionPrompt` 路径里被调用；Web 和 TUI 的合并确认路径不记住命令。同一条命令下一轮还会再问。
3. `FileReviewService.reviewAndWrite` 在每次写入前同步调用 `FileReviewPrompt.review`。改前询问和本轮允许编辑都走这条管道，因此每改一个文件停一次。

技术目标：

1. 已隔离且沙箱能关住、又不是删除或已知联网、又没有外部路径的命令，改前询问和本轮允许编辑下直接放行，不弹合并确认。
2. 合并确认增加“本轮允许这条命令”和“始终允许这条命令”。决定写回 `PermissionManager`，本轮或持久生效。
3. 改前询问下，工作区内写文件不再每次询问路径，也不再每次确认 Diff。本轮改后验证之后，按当前执行工作区集中审查本轮 Diff。
4. 删除、网络、外部路径、未隔离危险命令、全部询问、计划、只读、无头改前询问、对外 MCP 无保存规则，全部保持现有拒绝或询问行为。

非目标：分类器；Windows / Linux 命令隔离；外部路径永久可写；默认打开网络；改变计划和只读的拒绝规则；改变无头和对外 MCP 的失败关闭；把会话标成待验收。

## 2. 设计约束

1. 复用现有分层。命令是否询问继续收口在 `permissions` 包。沙箱判断继续收口在 `sandbox` 包。本轮 Diff 审查落在 `tools` 包的新服务，不写进 `AgentLoop` 的渲染或会话格式。三端只提供 Adapter。
2. 不新建专用包，也不留“减少确认”空壳类。新能力通过既有扩展点接入：`CommandApprovalPrompt` 增加记住选项；`FileReviewPrompt` 增加本轮审查入口；`AgentLoopListener` 增加本轮审查回调。
3. 路径比较继续走 `CanonicalPath`。越界、敏感文件、忽略规则失败关闭保持现状。
4. 注释一律中文。类型名、方法名、命令和对外协议保持原样。
5. 旧公共构造器和方法尽量保留。`CommandApprovalDecision` 和 `CommandApprovalRequest` 扩展字段时保留旧工厂方法。
6. 测试通过公共接口验证行为。证明旧失败关闭仍然生效、新默认减少打断时，测试输入可以继续写出 `sh -c`、`rm`、`curl` 等。
7. 实现时先更新 `design-standards.md` 第 6.9 条之外的相关条款（命令审批和 Diff 审查时机），再改代码。先改规范，再改代码。
8. 不引入新模型、新 HTTP 框架或第三方沙箱库。Git 继续走 `GitProcessRunner`。

### 2.1 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 危险命令判定 | `sh`/`bash`/`node`/`python` 等一律判危险 | 拆成“高后果”和“需沙箱”两类。高后果仍询问；需沙箱在已隔离时直接放行 |
| 合并确认选项 | 只允许或拒绝 | 增加 `ALLOW_TURN` 和 `ALLOW_ALWAYS` 对应的记住选项 |
| 命令记住 | 只有旧 `PermissionPrompt` 路径记住 | 三端合并确认都写回 `PermissionManager` |
| 写文件管道 | 每次写入前同步 `FileReviewPrompt.review` | 改前询问和本轮允许编辑跳过单次审查；全部询问保持 |
| 本轮 Diff 审查 | 没有 | 新增 `TurnReviewService`，本轮改后验证之后调用 |
| 本轮工作区快照 | 只在 Git 检查点里 | `TurnState` 记住本轮检查点哈希；审查对照该哈希；没有检查点时审查仍可查看但撤销禁用 |

## 3. 总体结构

```mermaid
flowchart TD
  callers[RunCommandTool 写工具] --> access[WorkspaceFileAccess]
  callers --> rules[PermissionManager]
  rules --> danger{高后果?}
  danger -->|删除 提权 关机| askUser[合并确认]
  danger -->|需沙箱| isolated{已隔离?}
  isolated -->|是| sandboxRun[直接在沙箱中执行]
  isolated -->|否| askUser
  askUser --> remember[写回本轮或持久允许]
  writeTools[write_file edit_file patch_file modify_file] --> review[FileReviewService]
  review --> modeCheck{当前模式}
  modeCheck -->|全部询问| perWrite[每次写入前确认 Diff]
  modeCheck -->|改前询问或本轮允许编辑| direct[直接写入 收集改动]
  loop[AgentLoop] --> verify[改后验证]
  verify --> turnReview[TurnReviewService]
  turnReview --> acceptOrUndo[接受或撤销本轮]
```

命令执行时序：

```mermaid
sequenceDiagram
  participant Tool as RunCommandTool
  participant PM as PermissionManager
  participant Sandbox as CommandSandbox
  participant UI as CLI TUI Web
  Tool->>PM: authorizeCommand
  PM->>PM: 判定高后果 需沙箱 已记住
  PM-->>Tool: 沙箱能关住则 allow 不弹窗
  Tool->>Sandbox: start
  Sandbox-->>Tool: 输出
  Note over PM,UI: 高后果 联网 外部路径 未隔离危险 全部询问 时走合并确认
  PM->>UI: 合并确认 含记住选项
  UI-->>PM: 允许本次 本轮允许 始终允许 或拒绝
  PM->>PM: 写回记住决定
  PM-->>Tool: allow 或 deny
```

本轮审查时序：

```mermaid
sequenceDiagram
  participant Loop as AgentLoop
  participant Verify as 改后验证
  participant Review as TurnReviewService
  participant UI as CLI TUI Web
  Loop->>Verify: 按现有规则跑验证
  Verify-->>Loop: 验证结论
  Loop->>Review: 当前是改前询问且工作区有变化时 openTurnReview
  Review->>UI: 展示本轮 Diff 列表
  UI-->>Review: 接受全部 或撤销本轮
  Review-->>Loop: 审查结论
  Note over Loop,Review: 本轮允许编辑或无变化时不审查
```

## 4. 模块设计

### 4.1 命令审批：沙箱先跑

`PermissionManager.authorizeCommand` 是唯一入口。本期拆分危险命令判定：

- 新增 `classifyHighStakesCommand(command, args)`：只返回删除、提权、关机、容器和集群控制、Git 破坏性操作、`npm publish` 这类高后果命令。`sh`/`bash`/`node`/`python` 不再算高后果。
- 保留 `classifyDangerousCommand`，但 `authorizeCommand` 改成先看 `classifyHighStakesCommand`。`sh -c` 不再因此触发询问。
- 新增 `canSandboxAutoApprove(command, args)`：当 `allowSandboxAutoApprove` 为真、`sandbox.status().isolated()` 为真、当前模式是 `ASK` 或 `EDIT_TURN`、`classifyHighStakesCommand` 返回空、`KnownNetworkCommands.needsNetwork` 为假、`pendingOutsidePaths` 为空时，返回真。

`authorizeCommand` 在改前询问和本轮允许编辑下：

1. 仍先走 `canRun`，计划和只读直接拒绝。
2. 仍先看已记住允许（本轮或持久）。
3. 若 `canSandboxAutoApprove` 为真，直接返回 `CommandAuthorization.allow(false, List.of())`，不调用 `approvalPrompt`。
4. 否则按现有逻辑组装合并确认。

全部询问下不走第 3 步。每条命令仍弹合并确认。这保持现有“希望命令也先过目”的语义。

- `canSandboxAutoApprove` 需要沙箱状态和交互标志。`PermissionManager` 当前不持有 `CommandSandbox`，也不区分交互与无头。本期给 `PermissionManager` 增加两个依赖：

- `CommandSandbox sandbox`：用于读取 `status().isolated()`。未注入时视为未隔离。
- `boolean allowSandboxAutoApprove`：只有交互会话（CLI、TUI、Web）注入真。无头和对外 MCP 注入假。

- `canSandboxAutoApprove(command, args)` 返回真当且仅当：

- `allowSandboxAutoApprove` 为真；
- `sandbox.status().isolated()` 为真；
- 当前模式是 `ASK` 或 `EDIT_TURN`（不是 `ASK_ALL`、`PLAN`、`READONLY`）；
- `classifyHighStakesCommand` 返回空；
- `KnownNetworkCommands.needsNetwork` 为假；
- `pendingOutsidePaths` 为空。

无头改前询问和对外 MCP 注入 `allowSandboxAutoApprove=false`，因此 `canSandboxAutoApprove` 恒为假，命令仍走 `DenyingCommandApprovalPrompt` 或 `RejectingCommandApprovalPrompt`，保持失败关闭。无头本轮允许编辑注入 `allowSandboxAutoApprove=true`，与交互行为一致。

`RunCommandTool` 不改。它仍按 `authorization.allowed()` 决定执行或返回错误。沙箱执行仍走 `sandbox.start`。

### 4.2 合并确认增加记住选项

`CommandApprovalDecision` 扩展：

```text
CommandApprovalDecision(
  boolean commandAllowed,
  List<String> allowedNetworkHosts,
  boolean allowUnparsedNetwork,
  List<Path> allowedOutsidePaths,
  CommandRemember remember
)
```

`CommandRemember` 是新增枚举：`NONE`、`TURN`、`ALWAYS`。旧工厂方法 `allowCommand()` 和 `deny()` 保持，`remember` 缺省为 `NONE`。

`CommandApprovalRequest` 扩展 `boolean canRemember` 和 `List<CommandRemember> rememberChoices`。三端按这两个字段决定是否展示记住选项。

`PermissionManager.authorizeCommand` 在合并确认返回后：

- `TURN`：把命令签名加入 `turnAllowedCommands`。
- `ALWAYS`：把命令签名加入 `allowedCommands` 并 `persist()`。
- `NONE`：不记住。

这复用现有 `applyCommandDecision` 的 `ALLOW_TURN` 和 `ALLOW_ALWAYS` 分支。`rememberCommandDecision` 仍保留给旧 `PermissionPrompt` 路径。

三端 Adapter 改动：

- Web `WebCommandApprovalBroker`：合并确认对话框增加“本轮允许这条命令”和“始终允许这条命令”两个按钮。`sanitize` 把记住决定透传给 `PermissionManager`。
- TUI `TuiCommandApprovalPrompt`：在“允许本次请求”和“拒绝”之外，增加“本轮允许”和“始终允许”两个按键。
- CLI `ConsoleCommandApprovalPrompt`：输入从 `y/n` 扩展成 `y/t/a/n`，分别对应本次、本轮、始终、拒绝。

### 4.3 删除和外部路径继续拦住

`classifyHighStakesCommand` 必须覆盖现有删除类：`rm`、`rmdir`、`del`，以及 Git 的 `reset --hard`、`clean`、`checkout --`、`restore --source`。这些仍走合并确认。

外部路径仍由 `pendingOutsidePaths` 判断。合并确认仍只对本次有效。`canSandboxSafely` 在有外部路径时返回假。

网络仍由 `KnownNetworkCommands.needsNetwork` 判断。已知联网命令仍先询问。`canSandboxSafely` 在已知联网时返回假。

未隔离系统上，`canSandboxSafely` 恒为假。危险命令和 `sh -c` 仍先确认。

### 4.4 无头和对外 MCP 不放宽

- `canSandboxAutoApprove` 在 `allowSandboxAutoApprove=false` 时恒为假，命令仍走各自原有的提示策略：

- 无头改前询问仍用 `DenyingCommandApprovalPrompt`，命令不跑。
- 无头本轮允许编辑注入 `allowSandboxAutoApprove=true`，沙箱能关住的命令可直接跑。
- 对外 MCP `McpServeServer` 注入 `allowSandboxAutoApprove=false`，仍用 `RejectingCommandApprovalPrompt`，没有已保存允许规则就拒绝。

写文件侧：

- 无头改前询问仍用 `RejectingFileReviewPrompt`，文件不写。
- 无头本轮允许编辑仍用 `AcceptingHeadlessFileReviewPrompt`，直接写入。
- 对外 MCP 仍用 `SavedAllowFileReviewPrompt`，只认已保存允许规则。

本期不改这些提示策略。

### 4.5 写文件：跳过单次 Diff

`FileReviewService.reviewAndWrite` 仍生成 Diff，但改成按模式决定是否调用 `FileReviewPrompt.review`：

- `AgentMode.ASK_ALL`：仍每次写入前调用。拒绝则该文件不写。
- `AgentMode.ASK` 和 `AgentMode.EDIT_TURN`：不调用。直接落盘。落盘前仍复核磁盘内容是否在审查期间被改过；这条复核保留，防止外部修改被覆盖。
- `AgentMode.PLAN` 和 `AgentMode.READONLY`：仍由 `PermissionManager.checkWrite` 在更上层拒绝，到不了 `FileReviewService`。

跳过单次审查时，`FileReviewService` 仍把这次写入记进 `SessionEditTracker`，供本轮审查和仓库摘要使用。

`PermissionManager.checkWrite` 在改前询问下不再调用 `PermissionPrompt.askDetailed`。工作区内可写路径直接允许。这去掉了“先问路径”。外部路径仍由 `resolveWritable` 拒绝。

### 4.6 本轮 Diff 审查

新增 `TurnReviewService`（`tools` 包）：

- `openTurnReview(cwd, turnStartCheckpoint)`：对照本轮开始时的检查点，列出工作区改动。改动列表来自 `GitCheckpointService.diffCheckpoint(cwd, turnStartCheckpoint)`，它覆盖文件工具写入和命令造成的工作区改动。`SessionEditTracker` 只用于运行时进度展示，不作为审查清单的唯一来源。
- `accept()`：保留改动，审查结束。
- `undo()`：调用 `GitCheckpointService.restoreCheckpoint(cwd, turnStartCheckpoint)`。没有检查点时返回错误，不撤销。
- `reviewPrompt.review(request)`：新增 `TurnReviewPrompt` 接口，三端实现。返回 `TurnReviewDecision`（`ACCEPT` 或 `UNDO`）。

`AgentLoop` 需要记住本轮开始时的检查点哈希。`createCheckpointIfConfigured` 目前忽略返回值。本期改成把返回的 `Optional<String>` 存入 `TurnState`。没有检查点（非 Git 仓库或创建失败）时，`TurnState.turnStartCheckpoint` 为空，`TurnReviewService` 不提供撤销，只提供接受。

`AgentLoop` 在 `maybeVerify` 之后、`finishTurn` 之前：

1. 若当前模式不是 `ASK`，跳过审查。
2. 若工作区相对本轮开始没有变化（`GitCheckpointService.hasUncommittedChanges` 为假，或 `diffCheckpoint` 返回空），跳过审查。
3. 否则调用 `TurnReviewService.openTurnReview`，等待用户决定。
4. `ACCEPT`：保留，本轮结束。
5. `UNDO`：恢复检查点。恢复后改后验证结论标为已失效。本轮结束。
6. 用户直接发下一轮：`AgentLoop` 不再运行，`ModeController.endTurn` 时视为 `ACCEPT`。

`TurnReviewPrompt` 三端 Adapter：

- Web：新增 `/api/sessions/{id}/turn-review` 接口和对应对话框。列出文件，可查看每个 Diff，接受或撤销。
- TUI：空闲时弹出审查界面，复用现有 Diff 渲染。
- CLI：列出文件，询问接受或撤销。

本轮允许编辑结束时，`AgentLoop` 不调用 `TurnReviewService`。改动直接视为已接受。

全部询问模式不调用 `TurnReviewService`。它已经在每次写入前确认过。

### 4.7 待审查状态

`AgentLoopListener` 增加 `onTurnReviewPending(boolean pending)`。三端据此显示“本轮改动待审查”。

待审查期间，`ModeController.switchIdle` 仍可被调用，但不自动接受或撤销。用户仍须先处理审查，或直接发送下一轮。

`SessionStore` 不新增事件。审查状态是会话空闲状态，不持久化。会话恢复后，若上一轮留下未审查改动，按“已接受”处理。

### 4.8 文档和规范

- 先改 `design-standards.md`：补上“已隔离且沙箱能关住的非高后果命令直接放行”；补上“改前询问下写文件不逐次确认 Diff，本轮结束后集中审查”。
- `CHANGELOG.md` 写明本期变化。
- `instruction/product-plan.md` 收口时更新现状。

## 5. 失败策略

| 失败 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- |
| 已隔离命令在沙箱中执行 | 追踪里看到命令和“已在沙箱中执行” | 继续 |
| 未隔离系统上的危险命令 | 仍弹出合并确认 | 按用户决定 |
| 删除命令 | 弹出合并确认，写明将删除的目标 | 按用户决定 |
| 需要网络或外部路径 | 仍按现有合并确认询问 | 按用户决定 |
| 隔离失败 | 命令不执行，说明隔离失败 | 本轮继续，工具返回错误 |
| 用户拒绝命令 | 命令未执行 | 本轮继续 |
| 本轮 Diff 审查中撤销 | 工作区回到本轮开始前 | 本轮结束 |
| 没有可用检查点却要撤销 | 说明无法自动撤销 | 本轮结束，提示用 Git 或手动恢复 |
| 待审查时直接发下一轮 | 留下“已接受上一轮改动” | 下一轮开始 |
| 无头改前询问下改文件 | 失败关闭，文件不写 | 本轮继续，工具返回错误 |
| 无头改前询问下跑命令 | 失败关闭，命令不跑 | 本轮继续，工具返回错误 |
| 对外 MCP 无保存规则 | 拒绝写入和跑命令 | 本轮继续，工具返回错误 |
| 取消本轮 | 留下已写入文件和 `(Interrupted)`。若工作区已有变化，空闲时提示待审查 | 本轮结束 |

## 6. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| `RunCommandTool` | 无变化。仍按 `authorization.allowed()` 决定执行 |
| `PermissionManager.authorizeCommand` | 增加 `canSandboxSafely` 分支；合并确认写回记住决定 |
| `FileReviewService.reviewAndWrite` | 按模式决定是否调用 `FileReviewPrompt.review` |
| `AgentLoop` | 本轮改后验证之后调用 `TurnReviewService` |
| `AgentLoopListener` | 增加 `onTurnReviewPending` |
| Web `WebCommandApprovalBroker` | 合并确认增加记住选项 |
| TUI `TuiCommandApprovalPrompt` | 合并确认增加记住按键 |
| CLI `ConsoleCommandApprovalPrompt` | 输入扩展为 `y/t/a/n` |
| `ModeController` | 不变。待审查时不自动接受或撤销 |
| 无头 `HeadlessRunner` | 不变。仍用 `DenyingCommandApprovalPrompt` 和 `RejectingFileReviewPrompt` |
| 对外 MCP `McpServeServer` | 不变。仍用 `RejectingCommandApprovalPrompt` 和 `SavedAllowFileReviewPrompt` |
| 测试 | 现有命令审批和 Diff 审查测试按新默认调整；新增沙箱先跑、记住和本轮审查测试 |

## 7. 实现顺序

1. 更新 `design-standards.md` 和 `CHANGELOG.md`。
2. 改 `PermissionManager`：拆分高后果和需沙箱；增加 `canSandboxSafely`；合并确认写回记住。
3. 改 `CommandApprovalDecision`、`CommandApprovalRequest` 和三端 Adapter：增加记住选项。
4. 改 `FileReviewService`：按模式跳过单次 Diff。
5. 新增 `TurnReviewService` 和 `TurnReviewPrompt`；`AgentLoop` 接入本轮审查。
6. 改测试，跑全量 `mvn clean test`。

前一步未完成时，不开始后一步的行为验收。

## 8. 测试方案

新增或调整的测试至少覆盖：

| 编号 | 场景 | 主要落点 |
| --- | --- | --- |
| T1 | macOS 已隔离、改前询问下，`sh -c` 读工作区文件不弹合并确认 | `PermissionManager`、`RunCommandTool` |
| T2 | 未隔离系统上，`sh -c` 仍弹合并确认 | `PermissionManager` |
| T3 | `rm` 删除工作区文件仍弹合并确认；拒绝后文件还在 | `PermissionManager`、`RunCommandTool` |
| T4 | `curl` 仍先询问网络；允许主机后本会话不再问 | `PermissionManager` |
| T5 | 合并确认选“本轮允许这条命令”后，本轮内同一条命令不再问；参数变了仍要问 | `PermissionManager` |
| T6 | 合并确认选“始终允许这条命令”后，写入权限规则，之后不再问 | `PermissionManager`、`PermissionStore` |
| T7 | 改前询问下连续改三个文件，过程中不弹路径询问和单次 Diff | `FileReviewService`、`WriteFileTool` |
| T8 | 全部询问下改文件仍先问路径再确认每一次 Diff | `FileReviewService` |
| T9 | 改前询问下本轮结束后出现集中审查，能看到三个文件的 Diff | `TurnReviewService`、`AgentLoop` |
| T10 | 审查中选择撤销后，文件回到本轮开始前 | `TurnReviewService`、`GitCheckpointService` |
| T11 | 审查未点选、直接发送下一轮后，改动保留，并出现“已接受上一轮改动” | `AgentLoop` |
| T12 | 本轮允许编辑结束时，不强制打开审查；删除和网络仍会确认 | `AgentLoop`、`PermissionManager` |
| T13 | 无头改前询问下改文件仍失败；本轮允许编辑下可直接写入 | `HeadlessRunner` |
| T14 | 无头改前询问下跑命令仍失败；本轮允许编辑下沙箱能关住的命令可直接跑 | `HeadlessRunner` |
| T15 | 对外 MCP 无保存规则时，写文件和跑命令仍拒绝 | `McpServeServer` |
| T16 | 待审查时切换模式，不自动接受或撤销 | `ModeController`、`AgentLoop` |
| T17 | 会话若绑定了 Worktree，审查按该 Worktree 比较 | `TurnReviewService` |
| T18 | 全量 `mvn clean test` 通过 | 全部测试 |

手工验收按产品设计第 6 节执行。技术设计确认前不开始实现，也不做这些验收。

## 9. 评审记录

- 0.1：根据已确认的产品设计 0.3 写出初稿。写明拆分高后果和需沙箱、合并确认增加记住、写文件按模式跳过单次 Diff、本轮结束后集中审查，以及无头和对外 MCP 不放宽。
- 0.2：评审补上 `PermissionManager` 注入 `CommandSandbox` 和 `allowSandboxAutoApprove`；补上 `TurnState` 记住检查点哈希；补上审查改动列表以 `diffCheckpoint` 为准；写明无头本轮允许编辑可与交互一致；补上无检查点时审查仍可查看但撤销禁用。
- 0.2：使用者确认，标为正式稿。
