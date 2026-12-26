# AgentCode 第二期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.6 |
| 日期 | 2026-12-24 |
| 对应产品设计 | [phase2-design.md](phase2-design.md) |
| 对应计划条目 | P2-01 ～ P2-04 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web |
| 读者 | 实现、评审、测试 |

本文把第二期产品设计落成可实现的技术方案。产品规则以 `phase2-design.md` 为准；本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md) 中的模式和约束。

## 1. 背景与目标

第一期已经接通检查点、取消、分页读取、Git 只读查询和写前 Diff 确认。当前缺口是：模型一开始就能改文件、跑命令；审批松紧不能按任务切换；读和搜挡不住 `.env`；命令获批后以本机用户权限执行。

技术目标：

1. 同一时刻只有一个当前模式。计划、只读、改前询问、本轮允许编辑、全部询问都落在这一个开关上。
2. 计划模式只开放读、搜、提问和公开网页查询。确认计划必须经过界面动作，确认后本轮继续执行。
3. 读、搜、列目录、Git 展示和命令读文件共用同一份路径规则。路径规则默认开启。`.agentcodeignore` 无法解析时失败关闭。
4. 命令仍先审批。macOS 上审批通过后再用 Seatbelt 限制写入范围、拒绝读取敏感文件，并默认关闭网络。其他系统保留审批并标明未隔离。

非目标：多模型、repo map、`AGENTS.md`、项目级 MCP、无头 `-p`、Hooks、子代理、强杀命令、Windows / Linux 完整隔离、云端沙箱。

## 2. 设计约束

1. 复用现有分层：`core`、`tool`、`tools`、`command`、`fs`、`permissions`、`git`、`session`。新增 `mode` 包，只放模式状态和工具裁剪。
2. 核心规则放在运行时和领域服务。三端只采集输入、展示模式和确认界面。
3. 新增依赖从外部传入。工具内不 `new` 模式控制器、路径规则或沙箱。
4. 缺省失败关闭：无交互时不确认计划、不放宽权限、不打开网络、不读取敏感配置文件。
5. 路径规则默认开启。`DefaultTools.create()`、生产装配、Web 文件预览和 Git 展示都必须走 `PathRuleService`。旧测试若要第一期排除目录行为，必须显式关掉路径规则。模式控制器可以缺省，路径规则不可以缺省放开。
6. 旧公共构造器和方法尽量保留。新能力通过重载或 `withXxx` 增加。
7. 不引入 JGit、新 HTTP 框架、新前端工程或第三方沙箱库。Git 继续走 `GitProcessRunner`。macOS 隔离调用系统自带的 `sandbox-exec`。
8. 测试通过公共接口验证行为。路径比较继续走 `CanonicalPath`。
9. 新增类型、方法、字段必须见名知义。注释一律中文。
10. 实现顺序按产品设计：先模式与计划，再忽略规则，最后沙箱。沙箱未交付前，命令保持第一期审批，界面标明未隔离。

### 2.1 命名约定

沿用第一期命名约定。本期新增：

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 模式枚举 | 英文稳定值，界面显示中文名 | `ASK` 显示“改前询问” |
| 斜杠命令参数 | 小写短名 | `/mode plan`、`/mode readonly`、`/mode ask`、`/mode edit`、`/mode ask-all` |
| 会话事件 | 小写加下划线 | `agent_mode` |
| 提示策略 | `*Prompt` | `PlanConfirmPrompt`、`SecretReadPrompt`、`CommandApprovalPrompt` |
| 计划提交工具 | 小写加下划线 | `present_plan` |
| 禁止 | 把模式做成项目配置字段 | 不新增 `mode` 配置项 |

### 2.2 与现有实现的差距

| 能力 | 现状 | 第二期技术动作 |
| --- | --- | --- |
| 模式 | 没有当前模式。写文件询问路径，只有危险命令才询问 | 每个会话一份 `ModeController`。默认 `ASK`。`PermissionManager.rebind` 必须带走同一个控制器和该会话的已允许主机集合 |
| 本轮允许全部编辑 | `PermissionManager` 已有 `ALLOW_ALL_TURN`，但 CLI 询问选项没有把它列出来 | 写文件询问增加“本轮允许这个文件 / 本轮允许编辑所有文件”。后者把模式切到 `EDIT_TURN` |
| 工具列表 | `AnthropicModelAdapter` 每次把 `tools.list()` 全部交给模型 | `AgentLoop` 按当前会话模式过滤后，把可见工具传给 `ModelAdapter.next`。适配器不保存会话模式 |
| 计划确认 | 助手最终回复会直接结束本轮 | 只有 `present_plan` 提交的计划全文才打开确认界面；确认执行后本轮继续 |
| 路径规则 | `WorkspaceFileAccess` 只排除内置目录，并检查 `canRead` | 默认接入忽略文件和敏感文件名单，不随模式开关消失 |
| 列目录 | `ListFilesTool` 自己拼路径，没有走 `WorkspaceFileAccess.resolveReadable` | 改为共用路径规则 |
| 命令执行 | `RunCommandTool` 审批后直接 `ProcessBuilder.start()` | 先检查模式和敏感路径，再合并命令、网络和外部路径授权，最后按沙箱启动。macOS 沙箱同时拒绝读取敏感文件 |
| 会话 | jsonl 保存消息、重命名、分叉和 worktree | 增加 `agent_mode` 事件。旧会话缺省为改前询问 |
| Web Git 面板 | `GitWorktreeService.diff` 直接返回文件 Diff | 敏感文件只显示“受保护” |

`PermissionManager.canWrite` 在询问选项里没有放入 `ALLOW_ALL_TURN`，但返回判断已经接受该决定。Web 侧通过单独入口把它映射进去。第二期把三端询问文案收口到同一组选项，避免 CLI 和 Web 行为继续分叉。

## 3. 总体架构

```mermaid
flowchart TB
  subgraph surfaces [交互层]
    CLI[AgentCodeCli]
    TUI[TuiApp]
    WEB[AgentCodeWebServer]
  end

  subgraph runtime [运行时]
    AGENT[AgentLoop]
    MODE[ModeController]
    REG[ToolRegistry]
    CTX[ToolContext]
  end

  subgraph services [领域服务]
    PERM[PermissionManager]
    PATH[PathRuleService]
    SANDBOX[CommandSandbox]
    APPROVE[CommandApprovalPrompt]
    REVIEW[FileReviewService]
    GITQ[GitQueryService]
    SESS[SessionStore]
  end

  CLI --> AGENT
  TUI --> AGENT
  WEB --> AGENT
  AGENT --> MODE
  AGENT --> REG
  REG --> CTX
  CTX --> MODE
  CTX --> PERM
  CTX --> PATH
  CTX --> REVIEW
  PERM --> APPROVE
  REG --> SANDBOX
  REG --> GITQ
  PATH --> GITQ
  CLI --> SESS
  TUI --> SESS
  WEB --> SESS
```

职责划分：

| 模块 | 对外职责 | 不负责 |
| --- | --- | --- |
| `ModeController` | 每个会话保存当前模式、校验切换、本轮结束时让 `EDIT_TURN` 过期 | 渲染、路径忽略、命令隔离、跨会话共享 |
| `ToolAccessPolicy` | 判断某个工具在当前模式下是否可见、是否允许执行 | 具体工具算法 |
| `PlanConfirmPrompt` | 展示计划全文并返回四个固定选项 | 改模式以外的执行 |
| `PathRuleService` | 解析忽略文件、判断敏感文件、统计跳过数量 | 询问用户、写磁盘 |
| `SecretReadPrompt` | 对未发现认证信息的配置文件询问本次是否允许读取 | 判定认证字段 |
| `CommandSandbox` | 在审批通过后限制可写范围、可读敏感文件和网络 | 决定要不要跑这条命令 |
| `CommandApprovalPrompt` | 一次确认命令、网络和外部路径 | 启动进程 |
| `PermissionManager` | 按当前模式做路径和命令审批 | 展示模式名 |
| 三端入口 | 显示模式、处理 `/mode` `/plan` `/act`、实现确认 Adapter | 工具裁剪算法 |

`RuntimeAssembler` 继续创建 `WorkspaceServices`。第二期把 `PathRuleService` 和 `CommandSandbox` 放进同一工厂，避免三端各自创建。`ModeController` 和 `SessionNetworkGrants` 不放进 `WorkspaceServices`：它们属于会话，不属于工作区装配。Web 多个会话各自持有一份控制器和一份已允许主机集合。模型适配器继续按工作区共享，不接收 `ModeController`。`PermissionManager.rebind` 更换工作区、`PermissionPrompt` 和 `CommandApprovalPrompt`，必须带走原来的 `ModeController` 和 `SessionNetworkGrants`。

## 4. 模块设计

### 4.1 P2-01 / P2-02 当前模式

五种模式互斥，对外只暴露一个当前值：

```java
public enum AgentMode {
  PLAN,
  READONLY,
  ASK,
  EDIT_TURN,
  ASK_ALL
}
```

中文名固定为：计划、只读、改前询问、本轮允许编辑、全部询问。新会话默认 `ASK`。

`ModeController` 是会话级对象，不写入项目配置。CLI / TUI 当前会话一份；Web 每个 `Conversation` 一份。切换执行工作区时模式保持不变，控制器实例也不重建。

```java
public final class ModeController {
  public AgentMode current();
  public AgentMode modeBeforePlan();
  public boolean isTurnRunning();
  public void beginTurn();
  public void endTurn();
  public ModeChangeResult switchIdle(AgentMode next);
  public ModeChangeResult confirmPlan(PlanConfirmChoice choice);
  public ModeChangeResult allowAllEditsThisTurn();
  public ModeChangeResult leavePlan();
}
```

切换规则：

1. 本轮未开始或已结束时，`/mode`、`/plan`、`/act`、TUI Shift+Tab 和 Web 选择器都可以改模式。
2. 本轮进行中，只接受两种界面动作：确认计划时选择执行，或写文件询问里选择“本轮允许编辑所有文件”。其他切换返回拒绝，文案要求先停止或等待本轮结束。
3. `EDIT_TURN` 只覆盖路径询问，不跳过 Diff。空闲切入 `EDIT_TURN` 作用于随后那一轮；该轮 `endTurn()` 时若仍是 `EDIT_TURN`，自动回到 `ASK`。若切入后没有发消息就改去其他模式，按普通空闲切换处理。
4. 进入 `PLAN` 时记住进入前的模式。`/act` 只在确认界面关闭、且本轮已结束或尚未开始时可用。离开计划时回到进入前的模式；若原来就是计划，回到 `ASK`。若上一模式是已过期的 `EDIT_TURN`，回到 `ASK`。
5. 切换执行工作区后，模式保持不变。路径规则按新的工作区根目录重新加载。`PermissionManager.rebind` 后，新权限对象继续引用同一份 `ModeController` 和同一份 `SessionNetworkGrants`。

回合边界只由 `ModeController` 对外暴露。三端每轮调用 `ModeController.beginTurn()` 和 `endTurn()`。`ModeController` 再调用 `PermissionManager.beginTurn()` 和 `endTurn()`。`PermissionManager` 通过同一个控制器判断本轮是否进行中。禁止三端分别给权限和模式各记一套回合状态。

`EDIT_TURN` 的写文件判定以 `ModeController.current()` 为准。`checkWrite` 在当前模式为 `EDIT_TURN` 时不再逐个询问路径。`PermissionManager.beginTurn()` 可以清理第一期的本轮路径记忆，但不得清掉空闲切入、且尚未结束的 `EDIT_TURN`。

`PermissionManager` 读取同一个 `ModeController`：

模式拒绝不能只返回布尔值。新增：

```java
public record WritePermission(boolean allowed, String denialMessage) {}

public WritePermission checkWrite(Path path);
```

`canWrite` 保留，内部改为调用 `checkWrite`。`FileReviewService` 在拒绝时使用 `denialMessage`。计划和只读的拒绝文案必须给出产品规定的下一步，不得写成路径越权。

| 模式 | 写文件 | 跑命令 |
| --- | --- | --- |
| `PLAN` / `READONLY` | 直接拒绝，不询问。拒绝文案给出下一步 | 直接拒绝，不询问 |
| `ASK` | 先问路径，再交给 `FileReviewService` 确认 Diff | 只有危险命令才询问。P2-04 之后，需要网络或外部路径时仍要授权 |
| `EDIT_TURN` | 不再逐个问路径，仍确认每一次 Diff | 与 `ASK` 相同 |
| `ASK_ALL` | 与 `ASK` 相同 | 每一条命令都询问。网络和外部路径授权仍按第 4.4 节合并确认 |

补充：

- `PLAN` / `READONLY` 下，已经记住的“始终允许编辑”暂时不生效。离开后原来的持久规则继续有效。
- 写文件询问选项改为不易混淆的两句：`本轮允许这个文件` 对应 `ALLOW_TURN`，`本轮允许编辑所有文件` 对应 `ALLOW_ALL_TURN`。只有后者调用 `ModeController.allowAllEditsThisTurn()`。
- `undo`、`checkpoint_restore(execute=true)`、保存或删除记忆、创建或更新待办，在 `PLAN` / `READONLY` 下一律拒绝。
- `/permissions` 继续展示存储位置和规则数量，并增加当前模式中文名。新会话第一次显示模式时，三端用一行说明当前模式和如何切换，不做成强制引导。

工具裁剪分两层，避免模型仍看到写工具，也避免漏网调用：

1. 发给模型的工具列表按 `ToolAccessPolicy.visibleTools(mode)` 过滤。
2. `ToolRegistry.execute` 在真正运行前再检查一次。模式从本次 `ToolContext` 读取，不保存在共享注册表里。不允许时返回错误，不执行工具。

`PLAN` 和 `READONLY` 允许的内置工具：

- `list_files`、`grep_files`、`glob_files`、`read_file`
- `git_status`、`git_diff`、`git_log`
- `checkpoint_list`、`undo_list`
- `list_memory`、`todo_list`
- `list_skills`、`load_skill`
- `list_mcp_resources`、`read_mcp_resource`、`list_mcp_prompts`、`get_mcp_prompt`
- `ask_user`
- `web_search`、`web_fetch`

仅 `PLAN` 额外允许：

- `present_plan`

`READONLY` 不提供 `present_plan`，也不打开计划确认。

`PLAN` 和 `READONLY` 拒绝的内置工具：

- `write_file`、`edit_file`、`patch_file`、`modify_file`
- `run_command`、`background_tasks`
- `save_memory`、`delete_memory`、`todo_create`、`todo_update`
- `undo`、`undo_all`、`checkpoint_restore`

MCP 动态工具：只有服务器明确给出只读标记时才允许。当前 `McpToolSummary` 没有该标记，第二期把无法判断的 MCP 工具视为不可用。`mcp_get_prompt` 只取提示文本，按只读处理。

`AnthropicModelAdapter` 和 Web 工作区现在共用一份按工作区创建的 `ModelAdapter`。第二期不把 `ModeController` 存进适配器。`AgentLoop` 每次调用模型前，按当前会话模式算出可见工具，再传给模型：

```java
public interface ModelAdapter {
  AgentStep next(List<ChatMessage> messages) throws Exception;

  default AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) throws Exception {
    return next(messages);
  }

  default AgentStep next(
      List<ChatMessage> messages,
      AgentLoopListener listener,
      List<ToolDefinition> visibleTools
  ) throws Exception {
    return next(messages, listener);
  }
}
```

旧的两参 `next` 保留。接口上的三参默认实现只回退到两参，会丢掉 `visibleTools`。`AnthropicModelAdapter` 必须覆盖三参 `next`，按本次传入的列表发送工具。`AgentLoop` 的生产路径必须调用三参重载。`CompactService` 和 `ReflectionService` 改为调用三参 `next`，并传入空工具列表，避免压缩或反思请求带上写工具。未覆盖三参方法的旧测试适配器可以暂时继续使用构造时的工具表。模式在确认计划后会于本轮中途变化，下一次 `next` 必须重新计算可见工具，不能在启动时拍一份快照。

`ToolContext` 增加 `ModeController`、`PathRuleService`、`SecretReadPrompt`。现有构造器保留。所有 `withXxx` 必须复制新增字段。漏拷会导致同一轮里前一次能按模式执行、后一次退回缺省。`SecretReadPrompt` 由该会话的 `ToolContext` 提供，不放进工作区共享装配。

系统提示按当前模式追加一段约束：计划模式要求先探索，再用 `present_plan` 提交计划；普通问答直接回复，不调用该工具。只读模式禁止提出改文件或跑命令。`AgentLoop` 在每次 `next` 前，把这段约束追加到仅用于本次请求的消息副本里，不写回会话，也不交给模型适配器保存。模式变化后，下一步模型调用使用新的提示。

```mermaid
flowchart TD
  idle[本轮已结束可输入] --> showMode[界面显示当前模式]
  showMode --> userSwitch{用户切换模式?}
  userSwitch -->|否| nextTurn[按当前模式处理下一条消息]
  userSwitch -->|是| applyMode[立即换成新模式]
  applyMode --> nextTurn
  running[本轮进行中] --> confirmSwitch{是否确认计划或选择本轮允许编辑所有文件?}
  confirmSwitch -->|是| applyMode
  confirmSwitch -->|否| rejectSwitch[拒绝切换并提示先停止或等待结束]
  turnEnd[本轮结束] --> editExpire{刚才是本轮允许编辑?}
  editExpire -->|是| backAsk[自动回到改前询问]
  editExpire -->|否| keepMode[保持当前模式]
```

### 4.2 P2-01 计划确认

计划确认是界面动作，不是对话内容。新增：

```java
public interface PlanConfirmPrompt {
  PlanConfirmDecision confirm(PlanConfirmRequest request);
}

public record PlanConfirmRequest(String planText) {}

public enum PlanConfirmChoice {
  EXECUTE_ASK,
  EXECUTE_EDIT_TURN,
  REVISE,
  STOP
}

public record PlanConfirmDecision(PlanConfirmChoice choice) {}
```

缺省实现 `RejectingPlanConfirmPrompt`：无交互时视为 `STOP`，保持计划模式。

新增只在计划模式可见的工具：

```java
public final class PresentPlanTool implements ToolDefinition {
  public String name() { return "present_plan"; }
}
```

`present_plan` 参数为 `planText`，内容至少包括要改哪些地方、准备怎么改、有哪些风险。`PresentPlanTool` 只校验参数并返回 `planText`，不调用确认界面，不改工作区，也不使用 `ToolResult.awaitUser`。现有 `awaitUser` 会结束当前轮，不能用于确认后还要继续执行的计划。

`AgentLoop` 执行到 `present_plan` 后：

1. 把该工具调用和 `planText` 写入消息。
2. 调用 `PlanConfirmPrompt.confirm`。TUI 确认等待放到工作线程，事件循环继续收键，与 Diff 审查相同。
3. 把用户选择写成该工具的结果，再按下面的确认结果处理。
4. 同一批里排在 `present_plan` 之后的工具调用全部跳过，不执行。确认执行后进入下一步模型调用，再按新模式提供工具。

计划模式下的普通最终回复只结束本轮，不打开确认界面。用户在计划模式里提问，模型可以直接回答，会话仍停在计划。

确认结果：

1. `EXECUTE_ASK`：切到 `ASK`，向消息列表追加一条内部继续指令，本轮继续调用模型。随后改文件仍先问路径，再确认 Diff。确认执行后，本轮剩余步数重置为 `maxSteps`，避免探索阶段耗尽步数。
2. `EXECUTE_EDIT_TURN`：切到 `EDIT_TURN`，同样继续本轮并重置剩余步数。仍确认每一次 Diff。
3. `REVISE`：结束本轮，保持 `PLAN`，回到输入框。用户下一条消息作为修改意见。助手改完计划后必须再次调用 `present_plan`。
4. `STOP`、直接回车、输入其他内容、或确认期间取消本轮：视为先停在这里。保持 `PLAN`，结束本轮。取消时仍按第一期追加 `(Interrupted)` 并保存会话。

内部继续指令写成 `AssistantProgressMessage`，不写成用户原文。这条消息只表示计划已确认、本轮继续执行，不得再走现有进度分支里自动追加的“Continue from your progress update”用户消息。确认界面打开期间，只接受这四个选项。此时普通对话输入、`/act` 和其他模式切换都不生效。对话里的“好的”“开始吧”不能离开计划。

计划模式允许网页搜索和抓取公开页面。`web_search` / `web_fetch` 继续走现有 `WebToolUrlGuard`，请求里只带查询词或 URL，不附带本地文件内容。

TUI 快捷命令：`/write`、`/edit`、`/patch`、`/modify`、`/cmd` 在计划和只读下拒绝。`/ls`、`/grep`、`/read` 仍可用，并遵守路径规则。

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as "CLI TUI Web"
  participant Loop as AgentLoop
  participant Mode as ModeController
  participant Model as ModelAdapter
  participant Prompt as PlanConfirmPrompt

  User->>UI: 切换到计划模式并发送任务
  UI->>Mode: 当前模式为 PLAN
  UI->>Loop: runTurn
  Loop->>Model: 只提供读搜提问、公开网页和 present_plan
  Model-->>Loop: present_plan planText
  Loop->>Prompt: confirm planText
  Prompt-->>User: 打开确认界面
  alt 选择确认并开始执行或本轮允许编辑
    User->>Prompt: 选项 1 或 2
    Prompt-->>Loop: EXECUTE_ASK 或 EXECUTE_EDIT_TURN
    Loop->>Mode: 本轮内切换模式
    Loop->>Model: 继续本轮并开放执行工具
  else 选择继续修改计划
    User->>Prompt: 选项 3
    Loop-->>UI: 结束本轮并保持计划
  else 先停在这里或取消本轮
    User->>UI: 选项 4、直接回车或取消
    Loop-->>UI: 保持计划模式，取消时留下 Interrupted
  end
```

三端 Adapter：

| 入口 | 实现 | 交互 |
| --- | --- | --- |
| CLI | `ConsolePlanConfirmPrompt` | 展示计划全文后读取 `1` `2` `3` `4` |
| TUI | `TuiPlanConfirmPrompt` | 覆盖层选择四个选项。确认等待放到工作线程，事件循环继续收键 |
| Web | `WebPlanConfirmPrompt` + `WebPlanConfirmBroker` | 对话框四个按钮。SSE 通知确认请求 |

四个选项文案三端保持一致：

1. 确认并开始执行
2. 确认并本轮允许编辑
3. 继续修改计划
4. 先停在这里

确认页必须说明：选 1 之后改文件仍先问路径、再确认 Diff；选 2 之后仍确认每一次 Diff。

### 4.3 P2-03 忽略规则和敏感文件

新增 `PathRuleService`，由 `WorkspaceFileAccess`、搜索、列目录、Git 展示、Web 文件预览和命令读文件共用。该服务默认开启。未显式关闭时，即使调用方仍使用旧的二参 `ToolContext`，读文件和搜索也必须拒绝敏感文件。

```java
public final class PathRuleService {
  public static PathRuleService defaultFor(Path workspaceRoot);
  public static PathRuleService disabled();
  public PathRuleSnapshot reload(Path workspaceRoot);
  public PathDecision decide(Path workspaceRoot, Path target);
  public boolean isSensitive(Path target);
  public boolean canOfferSecretRead(Path target);
}
```

`WorkspaceFileAccess` 在 `ToolContext` 未提供 `PathRuleService` 时，使用 `PathRuleService.defaultFor(cwd)`。`defaultFor` 返回该工作区当前快照，不每次新建一份空规则。生产路径上，三端 `reload`、`WorkspaceFileAccess`、Git 展示和 Web 预览使用同一份 `PathRuleService`。`disabled()` 只给需要第一期排除目录行为的测试使用，生产代码不得调用。

每轮开始前，三端先调用 `reload`。Web 文件预览和 Git 面板在展示前也要 `reload`，不能只依赖助手开轮检查。`.agentcodeignore` 不存在时，只使用内置排除目录和敏感文件名单。无法解析时：

- 保留用户这条消息
- 向界面说明无效行和改法
- 本轮拒绝阅读、搜索、列目录、改文件，以及会展示文件内容的 Git 查询
- Web 文件预览和 Git 面板一并失败关闭，错误只含无效行，不含文件内容
- `defaultFor` 拿到的同一份快照同样失败关闭
- 用户再次发送消息时，继续提示同一处无效行

解析规则：

1. 一行一条。空行忽略。`#` 开头为注释。
2. 规则相对当前执行工作区根目录匹配。
3. 支持 `*`、`**` 和目录后缀 `/`。不含 `/` 的模式匹配任意层级的同名路径。以 `/` 结尾的规则排除该目录及其子路径。`**` 跨目录。
4. 以 `!` 开头的否定规则本期不生效，直接跳过。忽略文件只能增加排除范围，不能把默认敏感文件重新变成可读。
5. 无法编译成路径匹配的行视为无效行。

路径判定顺序：

1. 路径必须落在当前工作区内，比较走 `CanonicalPath`。
2. 命中内置排除目录，例如 `.git`、`target`、`node_modules`，视为不可访问。
3. 命中 `.agentcodeignore`，视为不可访问。
4. 命中敏感文件名单时，默认拒绝。`.env.example`、`.env.sample`、`.env.template` 除外。
5. `.npmrc`、`.pypirc`、`.netrc` 若本地判定未发现认证字段，可询问本次是否允许读取。
6. 其余路径继续走原有 `canRead`。

敏感文件封闭名单与产品设计第 4.3 节一致。判定只看文件名或后缀，不把文件内容送进对话。

`.npmrc`、`.pypirc`、`.netrc` 的本次读取：

1. `PathRuleService` 在本地读取文件，查找 `_auth`、`_authToken`、`_password`。判定过程的原文不进入工具结果，也不进入模型上下文。
2. 发现认证字段：直接拒绝，不询问，不展示内容。
3. 未发现认证字段：调用 `SecretReadPrompt`。用户同意后，只允许这一次读取，并提示内容将进入对话。这一次授权在读取完成后立即失效。
4. 用户拒绝或无法询问：不返回内容。
5. `.env` 和私钥不走这条出口。写入这三类配置文件一律拒绝。
6. 搜索、找文件、列目录不走本次读取出口。它们跳过这些文件，并在结果末尾只报告跳过数量。

直接读取被拒绝时，错误信息不得包含文件内容。搜索跳过受保护路径时，用户能看到跳过数量，看不到路径和内容。

`git_status`、`git_diff` 和 Web Git 面板对敏感文件只显示“受保护”。`GitQueryService.readDiff` 在指定敏感路径时不返回 Diff 正文。未指定路径的全量 Diff 必须删掉敏感文件对应的片段，再交给模型或界面。

命令如果明确读取敏感文件，拒绝执行。检查范围包括可执行名后的参数，以及 `sh -c` 脚本里出现的敏感文件名。未经本次同意，命令也不能读取 `.npmrc`、`.pypirc`、`.netrc`。用户刚同意的那一次读取，只覆盖紧接着的那一次读文件或那一条明确点名该文件的命令。

`WorkspaceFileAccess.resolveReadable` 改为先问 `PathRuleService`，再问 `canRead`。`ListFilesTool` 不再自己做可读检查。TUI `/read`、`/grep`、`/ls` 和 Web `WorkspaceFileService.readText` 走同一入口。

```mermaid
flowchart TD
  turnStart[本轮开始] --> ignoreReady{忽略文件可解析?}
  ignoreReady -->|否| explainOnly[保留消息并说明无效行 拒绝读写文件、Web 预览和 Git 展示]
  ignoreReady -->|是| requestPath[读搜列目录或展示 Diff]
  requestPath --> inWorkspace{路径在工作区内?}
  inWorkspace -->|否| denyOutside[拒绝且不返回内容]
  inWorkspace -->|是| builtinSkip{内置排除目录?}
  builtinSkip -->|是| hidePath[视为不可访问]
  builtinSkip -->|否| ignoreFile{命中 .agentcodeignore?}
  ignoreFile -->|是| hidePath
  ignoreFile -->|否| secretFile{默认敏感文件?}
  secretFile -->|是| secretKind{是配置文件且未发现认证信息?}
  secretKind -->|否| denySecret[直接读取则拒绝 搜索则只计跳过数量]
  secretKind -->|是| askOnce[询问是否本次允许读取]
  askOnce -->|拒绝或无法询问| denySecret
  askOnce -->|同意| allowOnce[只允许这一次读取]
  secretFile -->|否| allowPath[继续原有可读或可写检查]
```

### 4.4 P2-04 命令沙箱

审批和隔离分开：`PermissionManager` 决定要不要跑、要不要确认，`CommandSandbox` 决定跑起来能碰到什么。计划和只读模式下，命令到不了沙箱。`RunCommandTool` 不再用 `canRun` 的布尔返回值直接启动进程。

```java
public interface CommandSandbox {
  SandboxStatus status();
  Process start(SandboxRequest request) throws IOException;
}

public record SandboxStatus(boolean isolated, String label) {}
```

`label` 只能是“已隔离”或“未隔离”。macOS 使用 `MacOsSeatbeltSandbox`，通过 `sandbox-exec` 加载本次生成的 profile。Windows 和 Linux 使用 `UnisolatedCommandSandbox`，直接启动进程，界面标明未隔离。

macOS 默认 profile：

1. 允许读取系统运行所需路径、工具链，以及当前工作区。
2. 拒绝读取敏感文件名单中的路径。固定文件名按工作区内对应路径拒绝；`*.pem`、`*.key`、`*.p12`、`*.keystore` 这类后缀规则使用路径正则，不依赖启动前扫到的文件列表。未获本次读取授权的 `.npmrc`、`.pypirc`、`.netrc` 同样拒绝。解释器和不点名文件的脚本也不能靠沙箱读到这些内容。每次启动命令前按当前工作区重新生成 profile。
3. 允许写当前工作区和本次临时目录。
4. 默认拒绝网络。
5. 允许读写构建缓存：`~/.m2/repository`、`~/.gradle/caches`、`~/.gradle/daemon`、`~/.gradle/wrapper`、`~/.npm`、`~/.cache`，以及工作区内的 `node_modules`、`.venv`、`target`。
6. 允许读取 `~/.m2/settings.xml`、`~/.gradle/gradle.properties`。
7. 不允许写家目录普通文件，不允许写 `~/.gradle/init.d` 和 `init.gradle`。
8. `~/.cache` 只开放构建缓存，不因此允许写整个家目录。

P2-03 交付后、P2-04 交付前，命令仍靠参数和 `sh -c` 脚本中的敏感文件名拦截，界面标明未隔离。P2-04 在 macOS 上用沙箱补上解释器绕过。非 macOS 继续标明未隔离，并保留命令字符串拦截。

其他语言若还要写工作区外路径，走“本次允许某一个工作区外路径”。该授权只对这一次命令有效。

命令授权接口：

```java
public interface CommandApprovalPrompt {
  CommandApprovalDecision approve(CommandApprovalRequest request);
}

public record CommandApprovalRequest(
    String commandSignature,
    boolean needsCommandApproval,
    String commandDanger,
    boolean needsNetwork,
    List<String> networkHosts,
    List<Path> outsidePaths
) {}

public record CommandApprovalDecision(
    boolean commandAllowed,
    List<String> allowedNetworkHosts,
    boolean allowUnparsedNetwork,
    List<Path> allowedOutsidePaths
) {}

public final class SessionNetworkGrants {
  public boolean isAllowed(String host);
  public void allow(String host);
}
```

`PermissionPrompt` 继续负责改前询问。命令是否执行，不再由 `canRun` 直接弹出 `PermissionPrompt`。`canRun` 只判断模式是否允许、命令是否已被记住拒绝，以及这次是否需要确认。真正的命令确认、网络授权和外部路径授权，一律由 `PermissionManager` 组装 `CommandApprovalRequest` 后调用 `CommandApprovalPrompt`，一次完成。`RunCommandTool`、后台任务启动和 `background_tasks` 重启都走这条合并确认，不得先问命令、再问网络。三端各自实现该策略。缺省实现 `RejectingCommandApprovalPrompt` 全部拒绝。领域服务不直接依赖 CLI / TUI / Web。TUI 的命令确认和敏感读取确认与计划确认相同，等待放到工作线程，事件循环继续收键。

旧的 `rebind(workspaceRoot, prompt)` 保留。它更换工作区和 `PermissionPrompt`，继续带走原来的 `ModeController` 和 `SessionNetworkGrants`；若调用方没有传入新的 `CommandApprovalPrompt`，沿用当前策略，缺省仍是拒绝。生产路径使用带 `CommandApprovalPrompt` 的重载，换成该会话的确认 Adapter。

`commandAllowed` 为 false 时，命令不执行。`needsNetwork` 为 true 且 `networkHosts` 为空时，按“需要网络”询问，不编造主机名。`allowedNetworkHosts` 和 `allowedOutsidePaths` 只包含用户本次明确允许的目标；请求里出现、但未出现在决定列表中的主机或路径继续拒绝。已经记住的命令允许，只跳过命令审批，不跳过网络授权和外部路径授权。

网络授权：

- 事先能判断要访问网络的命令，先询问再执行。至少包括：`curl`、`wget`、`npm install`、`pip install`、`git fetch`、`git pull`。能解析出主机时写入 `networkHosts`；解析不出时把 `needsNetwork` 设为 true，按“需要网络”询问，不编造主机名。
- 如果命令审批和网络授权同时需要，合并成一次确认。
- 用户允许某个主机后，本会话内访问同一主机不再重复询问。这不是打开全部网络。已允许主机记在该会话的 `SessionNetworkGrants`，不写进 `permissions.json`，也不放进工作区共享的 `PermissionManager`。
- `SessionNetworkGrants` 与 `ModeController` 一样由会话持有。`PermissionManager.rebind` 必须带走同一份集合。Web 两个会话不得共用。进程重启或恢复会话后，已允许主机不恢复，需要时重新询问。分叉会话不复制父会话的已允许主机。
- 解析不出主机时，用户允许的“需要网络”只覆盖这一条命令，不记入 `SessionNetworkGrants`。
- 事先判断不了的命令，先按默认限制执行。若因网络被拒绝，再询问是否允许该主机，并重试一次。
- 网络拒绝的判定信号至少包括：`sandbox-exec` 的网络拒绝日志、连接被拒绝或网络不可达，以及命令输出中的对应错误。只有命中这些信号才询问并重试。普通非零退出不触发网络询问。
- 无交互时不自动打开网络。

工作区外路径授权：

- 事先能从命令参数判断出的工作区外路径，先合并询问。
- 判断不了的命令，先按默认沙箱执行。因写入或访问工作区外路径被拒绝后，再询问该路径，并只重试一次。
- 外部路径拒绝的判定信号至少包括：`sandbox-exec` 的越权写入或访问日志、对工作区外路径的 `EPERM` / `EACCES`，以及命令输出中的对应错误。只有命中这些信号，并且能确定被拒绝的路径时，才询问并重试。普通非零退出、文件不存在或工作区内权限错误不触发外部路径询问。
- 失败后的询问由 `RunCommandTool` 或 `PermissionManager` 调用 `CommandApprovalPrompt`。`CommandSandbox` 只返回启动结果和拒绝原因，不询问用户。
- 补问请求只包含尚未授权的主机或外部路径，`needsCommandApproval` 为 false，不再重复询问已经通过的命令审批。
- 同一条命令因网络最多重试一次，因外部路径最多重试一次。
- 用户本次允许某一个工作区外路径后，只对这一次命令有效。
- 该确认可与命令审批、网络授权合并成一次。
- 无交互时不自动放开外部路径。

Seatbelt 对主机名的过滤能力有限。本期实现约定：

1. 未授权时，profile 关闭网络，命令不能访问任何主机。
2. 用户允许某个主机后，该会话的 `SessionNetworkGrants` 记下该主机。
3. 随后真正需要出网的那一次命令，profile 允许出网；命令结束后，后续无关命令仍默认关闭网络。
4. 界面和询问文案按主机展示，不向用户声称已经做到按主机过滤数据包。

隔离失败时，命令不执行，工具返回明确原因。停止本轮时，仍允许当前命令做完，不强杀进程。

`RunCommandTool`、后台任务启动和 TUI `/cmd` 都必须经过同一个合并确认和同一个 `CommandSandbox`。TUI `/cmd` 继续映射到 `run_command`，不得另开一条绕过审批的启动路径。网页搜索和抓取不走命令沙箱。

macOS 上如果找不到 `sandbox-exec`，视为隔离失败，不回退到未隔离执行。

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant Tool as RunCommandTool
  participant Mode as ModeController
  participant Path as PathRuleService
  participant Perm as PermissionManager
  participant Prompt as CommandApprovalPrompt
  participant Sandbox as CommandSandbox

  Tool->>Mode: 当前模式是否允许命令
  alt 计划或只读
    Mode-->>Tool: 拒绝并给出下一步
  else 允许执行
    Tool->>Path: 命令是否明确读取敏感文件
    alt 敏感文件未授权
      Path-->>Tool: 拒绝执行
    else 路径允许
      Tool->>Perm: 组装 CommandApprovalRequest
      alt 需要命令审批、网络授权或外部路径授权
        Perm->>Prompt: approve CommandApprovalRequest
        Prompt-->>Perm: CommandApprovalDecision
      end
      alt 拒绝或无法询问
        Perm-->>Tool: 不执行
      else 允许
        Tool->>Sandbox: 按默认限制启动
        Sandbox-->>Tool: 输出或拒绝原因
        alt 执行后发现网络或外部路径被拒绝且事先判断不了
          Tool->>Perm: 按判定信号组装补问请求
          Perm->>Prompt: approve 该主机或该外部路径
          Prompt-->>Perm: CommandApprovalDecision
          Perm-->>Tool: 允许并重试一次，或保持拒绝
        end
      end
    end
  end
```

## 5. 接口变更

### 5.1 运行时

| 类型 | 变更 |
| --- | --- |
| `AgentLoop` | 调用模型前传入当前会话可见工具，并注入仅用于本次请求的模式系统提示。仅在 `present_plan` 后打开确认界面；同一批后续工具跳过；确认执行后继续本轮并重置剩余步数。现有构造器保留，新增 `setPlanConfirmPrompt` |
| `ModelAdapter` | 新增带 `visibleTools` 的 `next` 重载。旧重载保留。生产适配器必须覆盖三参方法。压缩和反思走三参重载并传入空工具列表 |
| `ToolContext` | 增加 `ModeController`、`PathRuleService`、`SecretReadPrompt`。`withXxx` 必须完整复制。未显式关闭时仍启用默认路径规则 |
| `ToolRegistry` | `execute` 从 `ToolContext` 做模式检查。`list()` 仍返回全部工具，供 `/tools` 使用 |
| `AnthropicModelAdapter` | 覆盖三参 `next`，使用本次传入的可见工具，不保存会话模式，不接收 `ModeController` |
| `PermissionManager` | 按模式拒绝或询问。新增 `checkWrite`，`EDIT_TURN` 以 `ModeController` 为准。`canRun` 不再直接弹命令询问。写文件询问增加全部编辑选项。`rebind` 更换工作区和确认策略，并带走同一个 `ModeController` 与 `SessionNetworkGrants`。命令确认走 `CommandApprovalPrompt` |
| `PathRuleService` | 增加 `defaultFor` 和仅供测试的 `disabled`。`defaultFor` 返回该工作区当前快照 |
| `DefaultTools` | 继续 `create(WorkspaceServices)`。默认带上路径规则。命令工具改为注入沙箱。注册 `present_plan` |
| `WorkspaceServices` | 增加 `pathRuleService()`、`commandSandbox()`。不持有 `ModeController` 或 `SessionNetworkGrants` |
| `RuntimeAssembler` | 创建工作区服务和共享模型适配器。会话入口再创建该会话的 `ModeController` 与 `SessionNetworkGrants`，只交给权限、循环和三端入口 |
| `PresentPlanTool` | 新增。只校验并返回 `planText`。只在计划模式可见 |
| `SessionStore` | 增加 `agent_mode` 事件的追加和恢复 |
| `SessionNetworkGrants` | 新增。保存本会话已允许主机。`rebind` 后保持，进程重启后清空 |
| 三端入口 | 显示当前模式和隔离状态；接入计划确认、敏感文件读取确认和 `CommandApprovalPrompt` |

### 5.2 斜杠命令

CLI 与 TUI 共用，登记到 `SlashCommandCatalog`：

| 命令 | 作用 |
| --- | --- |
| `/mode` | 列出五种模式的中文名、当前项和对应命令 |
| `/mode plan` `/mode readonly` `/mode ask` `/mode edit` `/mode ask-all` | 空闲时切换模式 |
| `/plan` | 进入计划模式 |
| `/act` | 确认界面关闭后离开计划 |
| `/status` | 增加当前模式和隔离状态 |
| `/permissions` | 增加当前模式 |

TUI 空闲时 Shift+Tab 循环顺序固定为：改前询问 → 本轮允许编辑 → 全部询问 → 计划 → 只读 → 改前询问。

### 5.3 Web API

| 方法 | 路径 | 作用 |
| --- | --- | --- |
| GET | `/api/state` | 增加 `mode`、`modeLabel`、`sandboxLabel`、`pendingPlanConfirm`、`pendingSecretReads`、`pendingCommandApproval` |
| POST | `/api/sessions/{id}/mode` | 空闲时切换模式。本轮进行中返回 409 |
| POST | `/api/plan-confirms/{id}` | 提交四个选项之一 |
| POST | `/api/secret-reads/{id}` | 提交本次是否允许读取配置文件 |
| POST | `/api/command-approvals/{id}` | 一次提交命令、网络和外部路径的决定。执行后的单主机或单路径补问复用同一结构 |
| GET | `/api/events` | 增加 `mode_changed`、`plan_confirm_requested`、`plan_confirm_resolved`、`secret_read_requested`、`command_approval_requested` |

会话未运行时切换模式立即生效。确认 id 不存在时返回 404。

### 5.4 会话格式

新增事件，旧读取逻辑忽略未知类型，因此旧会话仍可恢复：

```json
{
  "type": "agent_mode",
  "sessionId": "abc",
  "agentMode": "PLAN",
  "previousMode": "ASK"
}
```

恢复规则：

1. 取最后一条 `agent_mode`。没有该事件时，视为 `ASK`。
2. 若最后模式是 `EDIT_TURN`，恢复为 `ASK`。
3. 分叉会话复制分叉时的模式；若当时是 `EDIT_TURN`，子会话写成 `ASK`。
4. 新会话不写旧模式，启动后为 `ASK`。

`SessionEvent` 增加 `agentMode`、`previousMode` 字段。现有构造器保留，新字段缺省为空。

## 6. 时序图

### 6.1 默认改前询问路径

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as "CLI TUI Web"
  participant Path as PathRuleService
  participant Loop as AgentLoop
  participant Tools as ToolRegistry
  participant Perm as PermissionManager
  participant Review as FileReviewService
  participant Sandbox as CommandSandbox

  User->>UI: 发送任务
  UI->>Path: reload 忽略文件
  alt 忽略文件无法解析
    Path-->>UI: 无效行
    UI-->>User: 保留消息并拒绝读写文件
  else 可以执行
    UI->>Loop: runTurn
    Loop->>Loop: 按 ASK 过滤可见工具
    Loop->>Tools: 执行工具
    Tools->>Path: 读搜时检查路径规则
    Tools->>Perm: 写文件先问路径
    Perm->>Review: 再确认 Diff
    Tools->>Perm: 需要时合并确认命令和网络
    Tools->>Sandbox: 审批通过后按沙箱执行
    Loop-->>UI: 本轮结束
    UI->>UI: 本轮结束时由 ModeController 让 EDIT_TURN 过期
  end
```

### 6.2 恢复会话时的模式

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as "CLI TUI Web"
  participant Store as SessionStore
  participant Mode as ModeController

  User->>UI: 恢复或分叉会话
  UI->>Store: 读取最后一条 agent_mode
  alt 没有该事件
    Store-->>Mode: 使用 ASK
  else 最后是 EDIT_TURN
    Store-->>Mode: 恢复为 ASK
  else 其他模式
    Store-->>Mode: 恢复该模式
  end
  Mode-->>UI: 显示中文模式名
```

## 7. 数据链路

```mermaid
flowchart LR
  UserInput[用户输入] --> ModeState[ModeController]
  UserInput --> Messages[内存 messages]
  ModeState --> ToolList[按模式过滤后的工具]
  Messages --> AgentLoop
  AgentLoop --> ModelReq[模型请求]
  ModelReq --> ToolCall[ToolCall]
  ToolCall --> PathRule[PathRuleService]
  ToolCall --> Perm[PermissionManager]
  ToolCall --> Sandbox[CommandSandbox]
  ToolCall --> Messages
  ModeState --> ModeEvent["session jsonl 的 agent_mode"]
  Messages --> SessionFile["session jsonl"]
```

| 数据 | 产生位置 | 存储 | 消费者 |
| --- | --- | --- | --- |
| 当前模式 | `ModeController` | 内存；变化时追加 `agent_mode` | 三端展示、工具过滤、权限询问 |
| 进入计划前的模式 | `ModeController` | 内存，并写入 `previousMode` | `/act` |
| 忽略规则快照 | `PathRuleService.reload` | 内存，按工作区根目录缓存 | 读、搜、列目录、Git、命令 |
| 敏感文件本次读取授权 | `SecretReadPrompt` | 仅当前这一次调用 | `read_file` 或点名该文件的命令 |
| 本会话已允许主机 | `CommandApprovalPrompt` | 该会话的 `SessionNetworkGrants`，进程内保存，不落盘。`rebind` 后保持；恢复会话或分叉后不继承 | 后续同主机询问 |
| 沙箱 profile | `MacOsSeatbeltSandbox` | 本次命令的临时文件，命令结束后删除 | `sandbox-exec` |
| 计划正文 | `present_plan` | 作为工具调用进入会话 | 确认界面、`AgentLoop` |
| 计划确认结果 | `PlanConfirmPrompt` | 作为 `present_plan` 的工具结果进入会话 | 模型、界面 |

模式不写入 `permissions.json`。持久化的始终允许规则继续留在原存储中，只是在计划和只读下暂时不生效。

## 8. 状态机

### 8.1 当前模式

```mermaid
stateDiagram-v2
  [*] --> ASK: 新会话
  ASK --> PLAN: /plan 或 /mode plan
  ASK --> READONLY: /mode readonly
  ASK --> ASK_ALL: /mode ask-all
  ASK --> EDIT_TURN: /mode edit 或询问中选择本轮允许编辑所有文件
  PLAN --> ASK: 确认并开始执行，或 /act 且进入前是 ASK
  PLAN --> EDIT_TURN: 确认并本轮允许编辑
  PLAN --> PLAN: 继续修改计划，或先停在这里
  EDIT_TURN --> ASK: 本轮结束
  READONLY --> ASK: /mode ask
  ASK_ALL --> ASK: /mode ask
```

本轮进行中，除图中“确认并开始执行”“确认并本轮允许编辑”“询问中选择本轮允许编辑所有文件”外，其他切换保持原状态并提示原因。

### 8.2 计划确认

```mermaid
stateDiagram-v2
  [*] --> Exploring: 进入计划并开始本轮
  Exploring --> Confirming: present_plan 提交计划
  Exploring --> [*]: 普通最终回复，保持计划
  Confirming --> ExecutingAsk: 选项 1
  Confirming --> ExecutingEdit: 选项 2
  Confirming --> WaitingRevise: 选项 3
  Confirming --> Stopped: 选项 4、无效输入或取消
  WaitingRevise --> Exploring: 用户提交修改意见
  Stopped --> [*]
  ExecutingAsk --> [*]
  ExecutingEdit --> [*]
```

## 9. 错误处理

| 场景 | 处理 | 是否中断本轮 |
| --- | --- | --- |
| 计划或只读下写文件、跑命令 | 工具错误，给出下一步 | 否 |
| 本轮进行中切换模式 | 拒绝切换，提示先停止或等待结束 | 否 |
| 确认计划时选择停止或输入无效 | 保持计划，结束本轮 | 是，仅结束当前轮 |
| 确认界面打开时取消 | 保持计划，追加 `(Interrupted)` 并保存 | 是 |
| 无交互确认计划 | 视为停止，不进入执行 | 是 |
| 计划模式下普通最终回复 | 结束本轮，不打开确认界面 | 是，仅结束当前轮 |
| 非计划模式调用 `present_plan` | 工具错误 | 否 |
| `present_plan` 缺少计划正文 | 工具错误，不打开确认界面 | 否 |
| 忽略文件无法解析 | 保留用户消息，指出无效行，拒绝读写文件、Web 预览和 Git 展示 | 否，本轮仍可回复说明 |
| 工作区外路径未授权 | 不访问该路径，说明需要授权 | 否 |
| 读取敏感文件或被忽略路径 | 工具错误，不返回内容 | 否 |
| 配置文件含认证字段 | 拒绝，不询问 | 否 |
| 配置文件本次读取被拒绝 | 不返回内容 | 否 |
| 搜索跳过受保护文件 | 返回可公开结果，并报告跳过数量 | 否 |
| 命令需要网络但未授权 | 不访问该主机，说明需要授权 | 否 |
| macOS 隔离失败 | 命令不执行，说明原因 | 否 |
| 当前系统尚未隔离 | 命令仍按审批执行，界面标明未隔离 | 否 |
| 用户拒绝 Diff 或取消本轮 | 仍按第一期处理 | 取消时结束当前轮 |

## 10. 安全与权限

1. 读、搜、glob、列目录、按文件 Diff、Web 文件预览都必须经过 `PathRuleService`。
2. 写路径必须先通过模式检查，再 `canWrite`，再 Diff 确认。敏感文件拒绝写入。
3. 路径规范化后不得逃出工作区。
4. 计划和只读必须同时过滤工具列表和执行入口。
5. 计划确认、敏感文件本次读取、网络授权和外部路径授权，在无交互时一律失败关闭。
6. 路径规则默认开启。生产路径和 `DefaultTools.create()` 不得因为漏注入而重新开放 `.env`。
7. 判定 `.npmrc` 等文件是否含认证字段时，原文不得进入对话、日志或工具结果。
8. 命令沙箱不能替代审批。未批准的命令不得启动。
9. macOS 隔离失败不得回退到未隔离执行。沙箱必须拒绝读取敏感文件，不能只靠命令字符串检查。
10. Web 新增接口只作用于本机会话，不新增鉴权；服务继续只监听本地端口。
11. 真实 Token 和密钥不得写入仓库、测试或示例。测试用临时目录里的假 `.env` 和假 `.npmrc`。

## 11. 兼容性

1. 不切换模式时，第一期的路径询问、危险命令询问和 Diff 确认保持可用。P2-04 交付后，已知要访问网络的命令会额外做网络授权；这是有意的行为变化。
2. 读文件和搜索仍可用，但要遵守忽略规则和敏感文件拒绝。这是有意的行为变化。
3. 旧会话没有 `agent_mode` 时，恢复为改前询问。
4. `DefaultTools.create()`、`new ToolContext(cwd, permissions)`、`new AgentLoop(...)` 继续可用。未注入模式控制器时，模式行为保持第一期，便于旧测试逐步迁移。
5. 路径规则不随这条兼容策略放开。`DefaultTools.create()` 和未关闭路径规则的上下文必须拒绝敏感文件。只有测试显式关闭后，才回到第一期排除目录行为。
6. 生产启动必须注入该会话的 `ModeController`。缺省测试若继续写文件，仍要注入接受审查的提示。未注入 `CommandApprovalPrompt` 时，需要确认的命令失败关闭，不再回退到 `PermissionPrompt` 询问命令。
7. `/permissions` 旧字段保留，只追加当前模式。
8. 会话回放忽略未知事件，旧版本打开新会话时不会因为 `agent_mode` 失败。
9. 实现时把 `agent_mode` 记入 `CHANGELOG.md`，说明旧会话缺省为改前询问。

## 12. 实施顺序

按依赖从底向上，不要四项同时改入口。

| 步骤 | 内容 | 完成标志 |
| --- | --- | --- |
| 1 | `ModeController`、工具过滤、权限按模式询问、三端显示和切换 | 五种模式可切换；计划和只读不能写文件、不能跑命令 |
| 2 | `present_plan`、计划确认提示和本轮继续执行 | 只有提交计划后才打开确认界面；对话里的“好的”不能离开计划 |
| 3 | `PathRuleService` 接入读、搜、列目录、Git 和命令 | `.env` 读不到，`.env.example` 可读，忽略文件损坏时失败关闭 |
| 4 | macOS Seatbelt、敏感文件拒读、网络和外部路径授权 | 未授权不能写工作区外普通路径；解释器不能读 `.env`；`npm install` 先询问网络 |

每步保持可运行。前一步的测试通过后再做下一步。沙箱未交付前，`/status` 和界面显示“未隔离”。

## 13. 测试方案

测试走公共接口，使用临时目录和真实文件，不模拟内部私有方法。macOS 沙箱测试在非 macOS 上跳过隔离断言，只断言标明未隔离。

| 编号 | 行为 | 入口 |
| --- | --- | --- |
| T1 | 新会话默认 `ASK`，`/mode` 能列出五种中文名 | `ModeController` + 斜杠命令 |
| T2 | `PLAN` / `READONLY` 下 `write_file` 和 `run_command` 被拒绝 | `ToolRegistry.execute` |
| T3 | 发给模型的工具列表不含写工具和命令工具 | `ToolAccessPolicy` |
| T3b | 两个会话处于不同模式时，传入 `next` 的可见工具不同 | `AgentLoop` + `ModelAdapter` |
| T4 | 本轮进行中 `/mode readonly` 被拒绝 | `ModeController.switchIdle` |
| T5 | 确认计划选择执行后，本轮继续且模式变为 `ASK` | `AgentLoop` + `present_plan` + 假的 `PlanConfirmPrompt` |
| T5b | 计划模式下普通最终回复不打开确认界面 | `AgentLoop` |
| T5c | `present_plan` 之后同一批剩余工具调用不执行 | `AgentLoop` |
| T5d | 确认执行后，下一次模型请求带上执行模式的系统提示，会话文件里没有这段临时提示 | `AgentLoop` |
| T6 | 确认期间取消，模式仍为 `PLAN`，消息含 `(Interrupted)` | `AgentLoop` |
| T7 | 无交互计划确认视为停止 | `RejectingPlanConfirmPrompt` |
| T8 | `EDIT_TURN` 在 `endTurn` 后回到 `ASK` | `ModeController` |
| T8b | 空闲切入 `EDIT_TURN` 后，随后那一轮写文件不再逐个问路径 | `ModeController` + `checkWrite` |
| T9 | 恢复会话时不把已过期的 `EDIT_TURN` 恢复回来 | `SessionStore` |
| T10 | 无 `.agentcodeignore` 且未显式关闭路径规则时，`read_file` 不能返回 `.env` 内容 | `read_file` / `DefaultTools.create()` |
| T11 | `.env.example` 可以读取 | `read_file` |
| T12 | 写入忽略规则后，搜索和 glob 看不到被排除路径；不含 `/` 的规则能匹配子目录同名路径 | `grep_files` / `glob_files` |
| T13 | 忽略文件损坏时，读和写都被拒绝，错误含无效行；未注入路径规则时 `defaultFor` 同样失败关闭 | `PathRuleService` + 工具 |
| T14 | 不含认证字段的 `.npmrc` 在同意后可读一次；含 `_authToken` 时拒绝 | `read_file` + 假提示 |
| T15 | 搜索跳过 `.env` 时只报告数量，不报告路径和内容 | `grep_files` |
| T16 | `git_diff` 对 `.env` 只显示受保护 | `GitQueryService` |
| T17 | `cat .env` 被拒绝 | `run_command` |
| T18 | macOS 上未授权命令不能写工作区外普通文件，也不能读取 `.env` 或新建的 `key.pem` | `MacOsSeatbeltSandbox` |
| T19 | `npm install` 在执行前询问网络；命令审批和网络授权合并成一次确认。`canRun` 不再单独弹出命令询问 | `RunCommandTool` + 假的 `CommandApprovalPrompt` |
| T19f | 生产适配器收到计划模式的可见工具后，请求里不含写工具 | `AnthropicModelAdapter` 或记录工具列表的测试适配器 |
| T19c | 事先判断不了的外部路径写入被拒绝后，询问并只重试一次 | `RunCommandTool` + 假提示 |
| T19b | Web 两个会话的模式互不影响；`rebind` 后模式仍在 | `ModeController` + Web 或权限重绑 |
| T19d | 同一会话允许某主机后，`rebind` 进入下一轮不再询问；另一个会话仍要询问 | `SessionNetworkGrants` + `PermissionManager.rebind` |
| T19e | 一条命令解析出两个主机时，只放开用户允许的那个主机 | `CommandApprovalPrompt` |
| T20 | 非 macOS 状态为未隔离，命令仍可按审批执行 | `UnisolatedCommandSandbox` |
| T21 | Web 切换模式、计划确认和取消接口 | `AgentCodeWebServer` |

界面手工验收沿用产品设计第 7 节的 12 步场景。CLI 至少走通：计划模式拒绝写入、确认界面用编号进入执行、只读拒绝修改、敏感文件拒绝读取。

## 14. 风险与对策

| 风险 | 影响 | 对策 |
| --- | --- | --- |
| 只过滤工具列表，执行入口未拦截 | 模型仍可能点名调用写工具 | `ToolRegistry.execute` 再检查一次 |
| `ToolContext.withXxx` 漏拷新字段 | 同一轮后半段模式或路径规则丢失 | 与第一期审查提示一样，所有副本方法同步改 |
| 计划确认后结束本轮 | 用户还要再发一条消息才能改文件 | 确认执行后继续当前 `runTurn` |
| 把任意最终回复当成计划 | 计划模式里的普通问答也会弹出执行确认 | 只有 `present_plan` 打开确认界面 |
| 路径规则靠调用方注入 | 漏接后 `.env` 重新可读 | 默认开启，测试显式关闭 |
| 模式挂在共享装配对象上 | Web 多会话串模式 | 每会话一份 `ModeController`，`rebind` 带走原实例 |
| 共享 `ModelAdapter` 保存当前模式 | 后一个会话看到前一个会话的工具列表 | 适配器不保存模式；`AgentLoop` 每次传入可见工具 |
| 已允许主机记在 `PermissionManager` 上 | Web 每轮 `rebind` 后重复询问，或两个会话互相放开网络 | 主机授权放进会话级 `SessionNetworkGrants`，`rebind` 带走原集合 |
| 把 `ModeController` 交给共享模型适配器 | 再次出现多会话串模式 | 适配器只接收本次可见工具 |
| `EDIT_TURN` 仍看权限对象自己的本轮标记 | 空闲切入后写文件仍逐个询问 | `checkWrite` 以 `ModeController.current()` 为准 |
| 三参 `next` 走默认回退 | 计划和只读仍把写工具发给模型 | `AnthropicModelAdapter` 必须覆盖三参方法 |
| `canRun` 继续直接询问 | 危险命令会先问一次，网络再问一次 | 命令确认只走 `CommandApprovalPrompt` |
| 把 `EDIT_TURN` 写进会话后原样恢复 | 下一轮仍不询问路径 | 恢复时若是 `EDIT_TURN` 则改为 `ASK` |
| 忽略文件损坏后仍让模型读文件 | 可能按旧规则或无规则搜索 | 每轮开始先 `reload`，失败则拒绝读写 |
| 搜索结果带出 `.env` 路径 | 泄露敏感文件位置 | 只报告跳过数量 |
| `sandbox-exec` 导致 Maven / Gradle 失败 | 日常构建不可用 | 按产品设计开放缓存、守护进程和用户配置只读 |
| Seatbelt 不能精确按主机过滤 | 授权粒度粗于文案 | 未授权时完全断网；授权后只对需要出网的那一次命令开放，并在设计中写明该限制 |
| 非 macOS 误显示已隔离 | 用户以为有沙箱 | 只有 Seatbelt 启动成功才显示“已隔离” |
| TUI 确认层堵在事件循环 | 按键无法送达 | 与 Diff 审查相同，等待确认时不占用无法收键的线程 |

## 15. 验收标准

第二期完成需同时满足：

1. 三端同一时刻只显示一个当前模式的中文名，默认是改前询问。
2. 计划模式不能改文件、不能跑命令；只有 `present_plan` 会打开确认界面；确认必须经过界面；确认后本轮继续执行。
3. 只读拒绝修改，并提示如何切回改前询问。
4. `.env` 不能被读、搜或 Diff 返回内容；`.env.example` 可以读取。
5. `.agentcodeignore` 生效；文件损坏时保留消息并失败关闭。
6. macOS 上命令默认隔离，构建可跑，网络默认关闭，沙箱内不能读取 `.env`；其他系统标明未隔离。
7. 相关自动化测试通过。

## 16. 封装、可用性与调用方影响

### 16.1 封装原则

1. 旧公共构造器和方法保留。未注入模式控制器时，旧测试的模式行为仍可按第一期运行。路径规则默认开启，需要第一期读文件行为的测试必须显式关闭。
2. 新依赖通过重载或 `withXxx` 传入。
3. 缺省策略失败关闭：无计划确认提示则不能离开计划，无敏感读取提示则不能读配置文件，无 `CommandApprovalPrompt` 则不能执行需确认的命令、不能出网、不能写工作区外路径。
4. 界面不解析忽略文件，不拼接 `sandbox-exec` 参数，不判断工具是否只读。
5. 后续若增加无头模式，只替换 `PlanConfirmPrompt`、`SecretReadPrompt` 和 `CommandApprovalPrompt`，不改路径规则和沙箱算法。

### 16.2 调用方影响

| 调用方 | 现有用法 | 影响 | 处理 |
| --- | --- | --- | --- |
| `RuntimeAssembler` | 创建权限、工具、模型 | 需要创建路径规则和沙箱；模式和主机授权属于会话 | 装配结果带上 `PathRuleService`、`CommandSandbox`。CLI / TUI / Web 再为当前会话创建 `ModeController` 和 `SessionNetworkGrants` |
| `AgentCodeCli` | 每轮 `permissions.beginTurn` / `endTurn` | 回合边界改由 `ModeController` 发出；还要加载忽略文件、处理确认期间取消 | 在 `runUserTurn` 调用 `ModeController.beginTurn` / `endTurn`，并接入路径规则 |
| `CliCommands` / `TuiCommands` | 处理 `/permissions` | 增加 `/mode` `/plan` `/act` | 命令目录和处理器一起改 |
| `TuiApp` | 状态栏、Shift 快捷键、快捷改文件；每轮 `permissions.beginTurn` | 显示模式和隔离状态；计划和只读拒绝写命令 | 回合边界改走 `ModeController`。空闲时处理 Shift+Tab。计划确认、命令确认和敏感读取确认都复用审查等待方式 |
| `AgentCodeWebServer` | 每轮 `rebind` 后新建 `AgentLoop` 和 `ToolContext` | 增加模式、计划确认、敏感读取和合并后的命令确认 | 每轮注入该会话的 `ModeController`、`PathRuleService`、`SecretReadPrompt`，并 `setPlanConfirmPrompt`。扩展 `/api/state` 和 SSE |
| `AnthropicModelAdapter` | 发送全部工具 | 必须按模式过滤，且不能保存会话模式 | `AgentLoop` 每次把当前会话可见工具传入 `next` |
| `ModelAdapter` | 两参 `next` | 旧调用方仍可用 | 新增三参重载。`AnthropicModelAdapter` 必须覆盖三参方法；生产路径必须走新重载 |
| `CompactService` / `ReflectionService` | `model.next(request)` | 旧重载会带上完整工具表 | 改为三参 `next`，传入空工具列表 |
| `PermissionManager.rebind` | 只更换工作区和 `PermissionPrompt` | 每轮重建后会丢掉会话状态 | 旧重载保留并带走 `ModeController` 与 `SessionNetworkGrants`。生产路径换上该会话的 `CommandApprovalPrompt` |
| `RunCommandTool` / `BackgroundTasksTool` | `canRun` 直接询问危险命令 | 再叠加网络确认会连问两次 | 改为合并后的 `CommandApprovalPrompt` |
| `GitQueryService` / `GitWorktreeService` | 直接返回 Diff | 敏感文件不能展示内容 | 展示前询问 `PathRuleService` |
| `WorkspaceFileService` | Web 预览工作区文件 | 可能读到 `.env` | 改为走 `PathRuleService` |
| `ListFilesTool` | 自己检查 `canRead` | 会漏掉忽略规则 | 改为 `WorkspaceFileAccess` |
| 写文件测试 | 注入允许权限和接受审查 | 默认模式仍是询问 | 生产路径注入 `ModeController` 后，测试显式设为 `ASK` 或 `EDIT_TURN` |
| 只读测试 | 二参 `ToolContext` | 默认已启用路径规则，`.env` 不再可读 | 需要第一期行为的测试必须显式关闭路径规则 |
| MCP 工具 | 启动后追加到注册表 | 计划模式默认不可用 | `ToolAccessPolicy` 把 `mcp_` 前缀且无法证明只读的工具排除 |

### 16.3 可用性要求

| 封装 | 失败时 | 调用方看到的结果 |
| --- | --- | --- |
| `ModeController.switchIdle` | 本轮进行中 | 拒绝，说明原因，模式不变 |
| `PlanConfirmPrompt` | 无交互、取消、无效输入 | 保持计划，不进入执行 |
| `PathRuleService.reload` | 忽略文件损坏 | 返回无效行，后续读写失败关闭 |
| `SecretReadPrompt` | 拒绝或无法询问 | 不返回文件内容 |
| `CommandSandbox.start` | profile 无法加载或 `sandbox-exec` 失败 | 命令不启动，返回隔离失败 |
| `AgentLoop` 计划确认 | 用户停止 | 本轮结束，会话保持计划模式 |

### 16.4 扩展点

- 新的 `PlanConfirmPrompt`：以后无头模式继续失败关闭，或由外部策略接管
- `PathRuleService`：以后若支持更多忽略语法，仍只允许增加排除范围
- `CommandSandbox`：Windows / Linux 以后可以增加实现，不改 `RunCommandTool` 主流程
- `WorkspaceServices`：继续作为工作区级服务入口

## 17. 设计模式与实现复用

第二期实现必须复用 [设计规范](design-standards.md)。本节只说明这些模式在本期如何落地。

| 模式 | 本期落点 | 实现时的检查 |
| --- | --- | --- |
| Strategy | `PlanConfirmPrompt`、`SecretReadPrompt`、`CommandApprovalPrompt`、`CommandSandbox`、现有 `PermissionPrompt` | 工具内不出现 CLI / TUI / Web 分支 |
| Adapter | 三端计划确认、敏感读取确认、`CommandApprovalPrompt` | 只转换输入输出 |
| Factory | `WorkspaceServices`、`DefaultTools.create`、`RuntimeAssembler` | 三端启动走同一装配顺序 |
| Facade | `PathRuleService`、`ModeController`、`CommandSandbox` | 调用方不直接解析忽略文件或拼接沙箱参数 |
| Pipeline | 命令执行：模式 → 路径规则 → 合并审批 → 沙箱 | 不得跳过其中一关 |
| Null Object | `RejectingPlanConfirmPrompt`、拒绝式敏感读取、`RejectingCommandApprovalPrompt` | 缺省必须安全 |
| Registry / Command / Observer | 现有工具注册表、工具接口、循环监听器 | 新工具和新事件继续走旧扩展点 |
| Cooperative Cancellation | `AgentLoop.cancel()` | 确认计划期间取消视为停止，并留下 `(Interrupted)` |

不在本期引入 DI 容器、通用中间件框架或事件总线。若实现中发现规范不够用，先更新 `design-standards.md`，再继续后续条目。

## 18. 参考

- [设计规范](design-standards.md)
- [第二期产品设计方案](phase2-design.md)
- [第一期技术设计方案](phase1-technical-design.md)
- [产品计划清单](product-plan.md)
- `src/main/java/com/agentcode/permissions/PermissionManager.java`
- `src/main/java/com/agentcode/tools/WorkspaceFileAccess.java`
- `src/main/java/com/agentcode/tools/RunCommandTool.java`
- `src/main/java/com/agentcode/core/AgentLoop.java`
- `src/main/java/com/agentcode/session/SessionStore.java`
