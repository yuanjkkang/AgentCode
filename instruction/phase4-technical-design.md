# AgentCode 第四期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.4 |
| 日期 | 2026-12-25 |
| 对应产品设计 | [phase4-design.md](phase4-design.md)（0.5 正式稿） |
| 对应计划条目 | P4-01 ～ P4-05 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web |
| 读者 | 实现、评审、测试 |

本文把第四期产品设计落成可实现的技术方案。产品规则以 `phase4-design.md` 为准；本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md) 中的模式和约束。

## 1. 背景与目标

第三期已经接通同一套系统提示、仓库摘要、项目 MCP 和权限种类。当前缺口是：同一套循环只能在 CLI、TUI、Web 里交互使用；没有控制台时，`ConsolePermissionPrompt` 仍会自动允许改文件一次；测试输出仍是普通命令结果；没有项目 Hooks；探索过程全部挤进主会话；`read_file` 只按 UTF-8 文本读取。

技术目标：

1. 增加 `-p` / `--print` 无头入口。同一套 `AgentLoop` 跑完一轮后退出。凡是需要人回答的询问一律失败关闭，不沿用“没有控制台时改文件默认允许一次”。
2. 识别产品列出的测试命令，记录通过或失败和失败摘要。CLI、TUI、Web 和无头输出都能单独看到这次结果。
3. 读取当前执行工作区 `.agentcode/hooks.json`，在工具前、工具后和本轮结束时运行钩子。`PreToolUse` 可以拒绝一次工具调用。钩子不另开审批。
4. 主代理可发起只读探索。子任务使用独立上下文，主会话只收回摘要和引用路径。
5. `read_file` 识别常见图片和 PDF。图片作为本轮附件交给能看图的模型；PDF 提取文本后按现有分页规则返回。无法解析时返回明确错误，不把二进制写进对话。

非目标：多模型切换、对外 MCP Server、`stream-json`、用单独退出码表示测试失败、`--dangerously-skip-permissions`、用户目录级 Hooks、子代理改文件或多层子代理、测试报告页、探索过程回放、OCR、扫描件版面还原、Windows / Linux 完整命令隔离、新的用户级配置中心。

## 2. 设计约束

1. 复用现有分层。无头入口留在 `cli`。测试识别和记录留在 `tools`。Hooks 放入新包 `hooks`。只读探索放入新包 `subagent`。图片和 PDF 识别留在 `tools`，模型附件协议留在 `core` 和 `model`。
2. 核心规则放在运行时和领域服务。三端只注入提示策略、展示测试结果和探索进度。工具内不写 CLI / TUI / Web 分支。
3. 新增依赖从外部传入。`AgentLoop` 不自己 `new` 钩子服务、探索运行器或无头提示。
4. 缺省失败关闭：未注入审查提示时拒绝写入。`-p` 必须注入无头失败关闭提示，不得继续使用 `ConsolePermissionPrompt` 的无控制台自动允许。
5. 写文件仍走 `FileReviewService` 管道。无头 `--mode edit` 只替换 Diff 确认策略，落盘前复核磁盘内容保持不变。
6. 旧公共构造器和方法尽量保留。新能力通过重载或 `withXxx` 增加。`ToolContext.withXxx` 必须拷贝全部字段。
7. 领域封闭判别值用枚举。协议字符串停在 Adapter 边界。`--mode`、`--output-format`、钩子时机和测试结论都先收成枚举，再在 CLI 参数、JSON 和界面上写出原文。
8. 外部进程的阻塞读取必须受超时约束。钩子进程的工作目录必须是当前执行工作区。超时或进程退出后结束等待并返回失败。
9. 测试通过公共接口验证行为。
10. 新增类型、方法、字段必须见名知义。注释一律中文。
11. 实现顺序按产品设计：P4-03、P4-04、P4-02、P4-01、P4-05。
12. 生产路径调用模型必须使用带可见工具列表的三参 `ModelAdapter.next`。
13. PDF 文本提取引入 Apache PDFBox。不引入 OCR、新 HTTP 框架或新前端工程。

### 2.1 命名约定

沿用现有约定。本期新增：

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 无头入口 | `Headless*` | `HeadlessRunner`、`HeadlessLaunch` |
| 无头提示 | `Denying*` / `Accepting*` | `DenyingPermissionPrompt`、`AcceptingHeadlessFileReviewPrompt` |
| 测试结果 | `Test*` | `TestCommandDetector`、`TestRunResult`、`TestRunStore` |
| Hooks | `Hook*` | `HookService`、`HookEvent`、`HookDecision` |
| 子代理 | `Explore*` / `Subagent*` | `ExploreTool`、`SubagentRunner` |
| 媒体读取 | `Media*` | `MediaKind`、`MediaAttachment` |
| 输出格式 | 英文稳定值，协议小写 | `TEXT` 的协议值为 `text` |
| 禁止 | 在 `ReadFileTool` 或 `RunCommandTool` 里判断当前是不是 `-p` | 无头差异通过提示策略和 `ToolContext` 传入 |

### 2.2 与现有实现的差距

| 能力 | 现状 | 第四期技术动作 |
| --- | --- | --- |
| 启动分流 | `AgentCodeCli.run()` 只分流 `--web`、`--tui` 和交互 CLI | 增加 `-p` / `--print`。与 `--tui`、`--web`、`--choose-folder` 互斥 |
| 无控制台审批 | `ConsolePermissionPrompt` 在 `System.console()==null` 时允许改文件一次、拒绝命令 | 不传 `-p` 时保持该行为。`-p` 改用失败关闭提示 |
| Diff 审查 | `EDIT_TURN` 仍确认每一次 Diff。无交互默认拒绝写入 | 仅无头 `--mode edit` 跳过确认界面，仍复核磁盘 |
| `ask_user` | 返回 `awaitUser`，本轮结束并等待下一条输入 | 无头立即返回无法提问，且不设置 `awaitUser` |
| 计划确认 | `present_plan` 成功后打开确认界面。缺省提示视为先停在这里，并把工具结果改成选择文案 | 无头不打开确认界面。计划全文必须留在标准输出或 JSON `result` |
| 命令结果 | `run_command` 只返回普通文本 | 测试命令额外写入 `TestRunStore`，三端单独展示 |
| 工具执行 | `AgentLoop.executeTool` 直接查注册表或 MCP 目录 | 先跑匹配的 `PreToolUse`，成功后再执行，执行后再跑 `PostToolUse` |
| 本轮结束 | `finishTurn` 只通知监听器 | 先跑 `Stop`，再 `onTurnComplete` |
| 探索 | 无 | 新增 `explore` 工具和独立子循环 |
| 读文件 | `Files.readAllLines` 按 UTF-8 分页 | 先按 `MediaKind` 分流。图片不按文本分页，PDF 先提取文本 |
| 模型请求 | 用户消息和工具结果都是纯文本 | 能看图时把图片附件写成 image 块。会话文件不保存原始二进制 |
| 监听器 | 只有工具开始、结果、进度和回合结束 | 增加测试结果、探索开始和探索结束的缺省空实现 |

`ConsolePermissionPromptTest` 继续覆盖“不传 `-p` 且没有控制台”的第三期行为。无头测试不得再依赖这条自动允许。

## 3. 总体架构

```mermaid
flowchart TB
  subgraph surfaces [交互层]
    CLI[AgentCodeCli]
    HEAD[HeadlessRunner]
    TUI[TuiApp]
    WEB[AgentCodeWebServer]
  end

  subgraph factory [装配]
    ASMBL[RuntimeAssembler]
    WS[WorkspaceServices]
  end

  subgraph runtime [运行时]
    AGENT[AgentLoop]
    REG[ToolRegistry]
    CTX[ToolContext]
    REPORT[TurnReport]
  end

  subgraph phase4 [第四期领域]
    HOOK[HookService]
    TEST[TestRunStore]
    SUB[SubagentRunner]
    MEDIA[MediaKind]
  end

  subgraph domain [既有领域]
    REVIEW[FileReviewService]
    PERM[PermissionManager]
    PATH[PathRuleService]
    MODEL[ModelAdapter]
  end

  CLI --> ASMBL
  HEAD --> ASMBL
  TUI --> ASMBL
  WEB --> ASMBL
  ASMBL --> WS
  CLI --> AGENT
  HEAD --> AGENT
  TUI --> AGENT
  WEB --> AGENT
  AGENT --> REG
  AGENT --> HOOK
  AGENT --> SUB
  AGENT --> REPORT
  REG --> REVIEW
  REG --> TEST
  REG --> MEDIA
  CTX --> PERM
  CTX --> PATH
  AGENT --> MODEL
  HOOK --> PATH
  SUB --> AGENT
  MEDIA --> PATH
```

职责划分：

| 模块 | 对外职责 | 不负责 |
| --- | --- | --- |
| `HeadlessLaunch` | 解析无头参数、读取任务文本、判定退出码 2 | 跑模型、渲染交互界面 |
| `HeadlessRunner` | 装配无头提示、执行一轮、写标准输出和标准错误、保存会话 | 改写工具算法 |
| `TurnReport` | 收集本轮拒绝动作、测试结果和是否跳过 Diff | 决定要不要批准 |
| `TestCommandDetector` | 判断一次 `run_command` 是不是测试命令 | 批准命令、跑沙箱 |
| `TestRunStore` | 保存本轮和最近一次测试结果 | 展示界面 |
| `HookService` | 读取并校验 `hooks.json`，按事件运行匹配钩子 | 弹出审批、改文件 |
| `ExploreTool` | 接收探索目标和范围，调用子任务运行器 | 自己搜索仓库 |
| `SubagentRunner` | 创建只读子循环，收回摘要和路径 | 改主会话全文、再派生下一层 |
| `MediaKind` | 按扩展名识别文本、图片、PDF 或未知二进制 | 调用模型 |
| `AgentLoop` | 在既有循环上插入钩子、记录测试和探索事件、无头下处理提问 | 解析 CLI 参数、渲染 Diff |

`HookService`、`TestRunStore` 由本轮执行上下文持有。CLI、TUI、Web 和无头不得各自再解析一份互相冲突的 `hooks.json`。`RuntimeAssembler` 继续只装配第三期共用服务；钩子按当前执行工作区在开轮时加载，因为 Web 会话可能绑定不同 worktree。

## 4. 无头任务

### 4.1 启动参数

`AgentCodeCli` 新增：

```java
@CommandLine.Option(names = {"-p", "--print"}, arity = "0..1", fallbackValue = "",
    description = "Run one headless task and exit")
String printTask;

@CommandLine.Parameters(arity = "0..1", description = "Headless task text when -p has no value")
String positionalTask;

@CommandLine.Option(names = "--mode", description = "Starting mode: plan, readonly, ask, edit, ask-all")
String modeOverride;

@CommandLine.Option(names = "--output-format",
    description = "Headless output format: text or json")
String outputFormat;
```

`-p` / `--print` 是无头开关。是否进入无头，以解析结果里是否出现该选项为准，不能只看 `printTask != null`。`fallbackValue = ""` 保证只写 `-p` 时也能启动无头。任务文本按下面顺序取第一个非空值：`-p` 自己的参数、位置参数、非终端标准输入。这样 `agentcode -p "任务"` 和 `agentcode -p --mode edit "任务"` 都能工作。`-p` 不得把后面的 `--mode`、`--output-format` 吃成任务文本。不传 `-p` 时若出现位置参数，退出 2，避免改变现有交互启动。

`HeadlessLaunch` 把协议字符串收成枚举：

```java
public enum OutputFormat {
  TEXT, JSON;
  public static OutputFormat fromWire(String raw);
}

public enum HeadlessExit {
  OK(0), RUNTIME(1), USAGE(2);
}
```

无法识别的 `--mode` 或 `--output-format` 视为参数错误，退出 2。`AgentMode.fromCommandName` 继续作为 `--mode` 的唯一解析入口。`edit` 对应 `EDIT_TURN`。

`AgentCodeCli` 改为 `Callable<Integer>`，`main` 使用 `execute` 的返回值退出。交互 CLI、TUI、Web 成功时仍返回 0。无头按第 4.5 节返回 0、1 或 2。

### 4.2 启动分流

```mermaid
flowchart TD
  startNode[AgentCodeCli.run] --> printOn{指定了 -p 或 --print?}
  printOn -->|否| oldPath[保持第三期分流]
  printOn -->|是| conflict{"同时指定 --tui --web 或 --choose-folder?"}
  conflict -->|是| usageFail[标准错误说明冲突 退出 2]
  conflict -->|否| formatOk{output-format 可识别?}
  formatOk -->|否| usageFail
  formatOk -->|是| readTask{有没有非空任务文本?}
  readTask -->|有参数| assemble[装配运行时并进入 HeadlessRunner]
  readTask -->|无参数且标准输入是终端| missingTask[说明缺少任务 退出 2]
  readTask -->|无参数且标准输入不是终端| readStdin[读取管道直到 EOF]
  readStdin --> stdinEmpty{管道内容去掉空白后为空?}
  stdinEmpty -->|是| missingTask
  stdinEmpty -->|否| assemble
  assemble --> runTurn[执行一轮]
```

约定：

1. 有任务参数就用参数，不再读标准输入。
2. 只写 `-p` 或 `--print` 时，仅当标准输入不是终端才从管道读取。判定使用 `System.console() != null` 表示标准输入连着终端。
3. 任务文本去掉首尾空白后为空，退出 2。
4. `--cwd`、`--resume`、`--fork`、`--model`、`--mock`、`--max-steps` 继续可用。
5. 无头不打开 JLine 行输入，不打印交互横幅，不进入斜杠命令循环。
6. `--mode` 也可用于交互 CLI、TUI 和 Web 启动：效果等于启动后立刻切到该模式。本次写了 `--mode`，覆盖恢复会话中的模式。没写 `--mode` 但恢复了会话，沿用会话模式；其中 `EDIT_TURN` 仍按第二期恢复为改前询问。应用 `--mode` 后，三端都把该模式写入当前会话。
7. `--output-format` 只能和 `-p` 一起用。不传 `-p` 却写了 `--output-format`，退出 2。未写 `--output-format` 时，无头默认 `text`。

### 4.3 无头装配

`HeadlessRunner` 复用 `CliSession` 的恢复、分叉、工作区绑定和保存，但注入另一套提示：

| 关口 | 无头实现 | 行为 |
| --- | --- | --- |
| 改文件审批 | `DenyingPermissionPrompt` | 一律拒绝，原因含下一步 |
| Diff 审查 | 默认 `RejectingFileReviewPrompt`；`--mode edit` 用 `AcceptingHeadlessFileReviewPrompt` | 后者直接接受，并在 `TurnReport` 记下跳过 Diff |
| 命令确认 | `RejectingCommandApprovalPrompt` | 需要确认的命令、网络和外部路径一律拒绝 |
| 计划确认 | `HeadlessPlanConfirmPrompt` | 不询问，视为先停在这里，并保留计划全文 |
| 敏感读取 | `RejectingSecretReadPrompt` | 拒绝本次读取 |
| `ask_user` | `ToolContext.headless=true` | 立即返回无法提问，不暂停本轮 |

`AcceptingHeadlessFileReviewPrompt` 只在当前模式是 `EDIT_TURN` 且本次是 `-p` 时注入。交互式 `--mode edit` 仍注入原来的 Diff 确认提示。

`PermissionManager.rebind` 必须换上 `DenyingPermissionPrompt`。不得在无头路径继续使用 `ConsolePermissionPrompt`。

所有无头拒绝提示在拒绝时调用 `TurnReport.recordDenial(action, reason, nextStep)`。运行时根据这份报告追加摘要，不从工具错误字符串里反推。

拒绝原因由运行时写成固定句式，不依赖模型转述。例如：

```text
无头任务不能在改前询问下改文件。可改用 --mode edit，或回到交互界面确认。
```

同类句式覆盖 Diff、危险命令、网络、外部路径、计划确认和敏感读取。

### 4.4 本轮执行与输出

```mermaid
sequenceDiagram
  participant Launch as HeadlessLaunch
  participant Runner as HeadlessRunner
  participant Session as CliSession
  participant Agent as AgentLoop
  participant Report as TurnReport
  participant Out as stdout
  participant Err as stderr

  Launch->>Runner: task session mode format
  Runner->>Session: resumeOrFork bindWorkspace
  Runner->>Agent: 注入无头提示 钩子 报告
  Runner->>Err: sessionId
  Runner->>Agent: runTurn
  Agent->>Report: 记录拒绝 测试 跳过 Diff
  Agent-->>Runner: messages
  Runner->>Session: save
  Runner->>Out: 最终文本或 JSON
  Runner->>Err: 进度 测试摘要 失败原因
```

文本模式：

1. 进度、工具名、测试摘要、会话编号、MCP 失败和错误原因写到标准错误。
2. 标准输出先写最终助手文本。若本轮有拒绝，运行时在其后追加拒绝摘要。若跳过了 Diff 确认，再追加一行：`无头编辑已跳过 Diff 确认`。
3. 没有拒绝、也没有跳过 Diff 时，标准输出只有最终文本。
4. 无头不把流式 token 打到标准输出，避免污染管道结果。
5. 启动后若有 MCP 服务器失败，把失败原因写到标准错误，不阻断任务。
6. 无头不跑回合后的反思，避免退出前再请求一次模型，也避免反思文本混进结果。

JSON 模式标准输出只写一份对象，字段至少包括：

```json
{
  "result": "最终文本",
  "sessionId": "abcd1234",
  "isError": false,
  "deniedActions": [],
  "tests": [],
  "skippedDiffReview": false
}
```

`deniedActions` 每项包含 `action`、`reason`、`nextStep`。`tests` 每项包含 `command`、`passed`、`exitCode`、`summary`。失败时也输出这份 JSON，且 `isError` 为 true。文本模式追加在最终文本后的拒绝摘要和跳过 Diff 说明，在 JSON 模式里分别进入 `deniedActions` 和 `skippedDiffReview`。

最终文本取本轮最后一条非空 `AssistantMessage`。达到步数上限时，仍输出已有结果，并保留现有步数上限说明。

无头计划模式提交计划后，`AgentLoop` 保留 `present_plan` 的计划全文作为工具结果，并另写一条说明：当前是无头任务，计划已给出，本轮停在确认之前。不得再把工具结果替换成“先停在这里”后丢掉计划正文。若最终助手文本不含计划正文，运行时把计划全文写入 `result`。

### 4.5 退出码

| 退出码 | 条件 |
| --- | --- |
| 0 | 本轮正常结束并给出最终文本。中间有操作被拒绝，或测试失败，仍为 0 |
| 1 | 模型失败、运行错误、取消、达到步数上限、忽略文件损坏、`hooks.json` 损坏 |
| 2 | 参数错误、界面冲突、缺少任务、无法识别的 `--mode` 或 `--output-format` |

取消：无头运行中 Ctrl+C 调用 `AgentLoop.cancel()`，留下 `(Interrupted)`，退出 1。忽略文件损坏时，仍保留任务文本并进入本轮，文件工具失败关闭，本轮结束后退出 1。`hooks.json` 损坏时，保留用户消息，指出错误，不执行工具，退出 1。

`isError` 与退出码一致：退出 0 时为 false，退出 1 或 2 时为 true。参数错误若已经指定 JSON，仍尽量输出 JSON；若参数本身无法解析，允许只写标准错误。

### 4.6 提问和计划

`AskUserTool` 在 `context.headless()` 为 true 时返回：

```text
当前是无头任务，无法向用户提问。请根据已有信息继续，或结束本轮。
```

该结果 `ok=false`，`awaitUser=false`。交互三端保持现在的 `awaitUser` 行为。

无头计划模式：`present_plan` 成功后不打开确认界面，`HeadlessPlanConfirmPrompt` 返回 `STOP`。`AgentLoop` 不得把计划工具结果替换成“先停在这里”后就丢掉计划正文。无头路径把计划全文写入本轮结果。

## 5. 结构化测试结果

### 5.1 识别

`TestCommandDetector.detect(String command, List<String> args)` 只承认产品列出的命令。先把 `command` 和 `args` 收成参数列表，再看第一个词的可执行文件名，去掉路径后比较。

| 可执行文件 | 判定为测试的条件 |
| --- | --- |
| `mvn`、`mvnw` | 参数含 `test` 或 `verify` |
| `gradle`、`gradlew` | 参数含 `test` |
| `npm`、`pnpm`、`yarn` | 参数含 `test` |
| `go` | 参数含 `test` |
| `cargo` | 参数含 `test` |
| `pytest` | 可执行文件本身就是 `pytest` |
| `python`、`python3` | 参数含 `-m` 且随后是 `pytest` |

`echo mvn test` 的第一个词是 `echo`，不算测试。参数可以夹带 `-q`、`-D...` 和路径。识别测试命令不等于批准命令。`python` / `python3` 仍按现有危险命令规则处理；无头下会被拒绝，拒绝结果不是一次测试记录。

### 5.2 记录

```java
public record TestRunResult(
    String command,
    boolean passed,
    int exitCode,
    String summary
) {}
```

`RunCommandTool` 在命令结束后，若识别为测试，则生成 `TestRunResult` 并写入本轮 `TestRunStore`。通过时 `summary` 可写成 `测试通过`。失败时从合并输出里截取关键失败行，默认不超过 40 行。完整输出仍按现有超长结果规则处理。

`TestRunStore` 同时保存两份视图：本轮 `tests` 数组，供无头 JSON 使用；以及最近一次测试结果，供 TUI 进度和 Web 追踪使用。最近一次结果跨轮保留，直到下一次测试命令覆盖它。

`AgentLoopListener` 新增：

```java
default void onTestResult(TestRunResult result) {
}
```

交互 CLI 先保留原命令输出，再追加一行，例如 `测试失败：3 个用例`。若无法统计用例数，则写成 `测试失败` 或 `测试通过`。TUI 进度区展示最近一次测试结果。Web 追踪新增 `test_result` 事件，不和普通 `tool_result` 混成同一种条目。无头把测试摘要写到标准错误；JSON 同时写入 `tests`。

测试失败不中断本轮，也不单独把无头退出码改成 1。

## 6. Hooks

### 6.1 配置

只读当前执行工作区 `.agentcode/hooks.json`。该文件由 `HookService` 直接读取，不走文件工具的 `decide` / `shouldSkip`，因为 `.agentcode` 在内置排除目录中。用户目录不放项目钩子。

建议结构：

```json
{
  "hooks": {
    "PreToolUse": [
      { "match": "write_file", "command": "python3", "args": [".agentcode/hooks/deny_write.py"] }
    ],
    "PostToolUse": [
      { "command": "python3", "args": [".agentcode/hooks/after_tool.py"] }
    ],
    "Stop": [
      { "command": "python3", "args": [".agentcode/hooks/on_stop.py"] }
    ]
  }
}
```

`HookEvent` 枚举值为 `PRE_TOOL_USE`、`POST_TOOL_USE`、`STOP`。配置里的协议字符串是 `PreToolUse`、`PostToolUse`、`Stop`。无法识别的时机使整个文件失败关闭。

`match` 可省略。省略时匹配所有工具。匹配值可以是内置工具名，也可以是 `mcp_` 动态工具名。比较使用精确工具名，不做模糊包含。

没有该文件时，行为与第三期相同。文件无法解析、字段类型不对或命令为空时，本轮开始就失败关闭。

### 6.2 执行

```mermaid
sequenceDiagram
  participant Agent as AgentLoop
  participant Hook as HookService
  participant Perm as PermissionManager
  participant Sandbox as CommandSandbox
  participant Tool as ToolRegistry

  Agent->>Hook: PreToolUse toolName input
  alt 钩子拒绝 失败 超时 或需要审批
    Hook-->>Agent: deny
    Agent-->>Agent: 工具不执行 不跑 PostToolUse
  else 允许
    Hook-->>Agent: allow
    Agent->>Tool: execute
    Tool-->>Agent: result
    Agent->>Hook: PostToolUse
    Hook-->>Agent: 失败只记录
  end
  Agent->>Hook: Stop
```

约定：

1. 钩子在当前执行工作区运行，工作目录为 `toolContext.cwd()`。
2. 钩子按 `command` + `args` 启动，不经过 shell。钩子走现有命令沙箱。`curl`、`wget`，以及 `sh` / `bash` / `python` / `python3` / `node` 带 `-c` 的调用，直接失败关闭。需要网络或工作区外路径时，也失败关闭，不调用任何审批提示。解释器可以启动工作区内脚本，例如 `python3 .agentcode/hooks/deny_write.py`；脚本路径必须经 `CanonicalPath` 解析后仍位于当前执行工作区内，否则失败关闭。这类调用仍受沙箱限制，但不因为解释器本身再弹审批。模型自己发起的 `python3` 或 `sh -c` 仍按现有危险命令规则处理，不受本条例外影响。
3. 单个钩子默认超时 30 秒。超时覆盖写入标准输入、等待进程和阻塞读取。进程退出后若输出流仍未关闭，也必须在短等待后返回，不得无限阻塞。超时后强制结束进程及其子进程。
4. 钩子标准输入写入一份 JSON：`event`、`toolName`、`toolInput`、`cwd`。`Stop` 没有工具名时，`toolName` 为空字符串。
5. `PreToolUse` 退出码 0 表示允许。退出码 2 表示明确拒绝。其他非 0、超时或无法启动都视为失败。拒绝或失败时，本次工具不执行，也不跑对应的 `PostToolUse`。
6. 钩子标准输出可以回给模型，但必须截断，默认不超过 4,000 字符。拒绝原因优先使用截断后的标准输出；没有输出时使用退出码说明。
7. `PostToolUse` 只在工具实际执行后运行。它失败不改写已经产生的工具结果。
8. `Stop` 在 `finishTurn` 里、`onTurnComplete` 之前运行。它失败不吞掉本轮已经给出的回答。
9. 计划和只读模式下，钩子仍可运行，但不能借钩子改文件或放开被模式禁止的工具。此时钩子沙箱禁止写入当前执行工作区；其他模式仍按现有沙箱允许工作区内写入。
10. 无头任务同样执行钩子。进度和失败原因写到标准错误。
11. 同一事件有多条钩子时，按配置顺序执行。`PreToolUse` 遇到第一条拒绝或失败即停止后续前置钩子。
12. 子任务里的工具调用同样经过 `HookService`。否则模型可以通过 `explore` 绕过前置钩子。`Stop` 只在主循环本轮结束时运行一次，子循环结束不跑 `Stop`。

`AgentLoop.setHookService(HookService hookService)`。未注入时保持第三期行为。生产路径必须注入。开轮时 `HookService.load(executionCwd)`；损坏则本轮失败关闭。

## 7. 只读探索子代理

### 7.1 工具

新增内置工具 `explore`：

| 参数 | 含义 |
| --- | --- |
| `goal` | 必填。探索目标 |
| `scope` | 可选。范围说明，例如目录或主题 |

`explore` 对主会话可见。计划和只读模式也可以调用，因为它不改文件。`ToolAccessPolicy` 把 `explore` 列入只读工具。子任务的可见工具不得包含 `explore`。

### 7.2 子循环

`SubagentRunner.run(goal, scope, parentContext)`：

1. 新建独立消息列表，写入子任务系统提示：只读探索，结束时给出摘要和引用路径。
2. 子任务模式固定为只读。可用工具与只读模式相同，但去掉 `ask_user`、`present_plan`、`explore` 和全部 `mcp_*` 动态工具。
3. 不注入会话 MCP 目录。不提供 `run_command`。
4. 复用当前执行工作区、路径规则、忽略规则和敏感文件拒绝。子任务使用独立的 `ToolContext`：复制执行工作区、路径规则和 `supportsImages`；Diff 审查、命令确认和敏感读取一律失败关闭；不向用户提问。
5. 子循环使用独立的 `AgentLoop`，步数上限与主循环相同。不向主会话监听器转发子任务的每一个工具结果。
6. 主循环监听器收到 `onExploreStart` / `onExploreEnd`。CLI 打印“只读探索已开始”和结束摘要。TUI、Web 在进度里显示同样状态。无头把开始和结束写到标准错误。

子任务结束后，主会话只追加工具结果：一份摘要，以及引用到的路径。路径从子任务实际成功读取或搜索命中的文件中收集，去重后列出。子任务里的全文搜索结果不进入主对话。

探索失败时，工具返回失败原因，主循环继续。子任务若尝试调用未提供的工具，注册表返回未知工具或模式拒绝，不影响主会话文件。

`DefaultTools` 注册 `ExploreTool`。`ExploreTool` 通过构造注入 `SubagentRunner`。现有装配是先建工具表、再建模型，且 `AnthropicModelAdapter` 构造时收下工具表。第四期装配顺序改为：

1. 创建 `WorkspaceServices` 和 `SessionMcpCatalog`
2. 先创建不含 `explore` 的内置工具表，供模型适配器构造
3. 创建模型
4. 创建 `SubagentRunner`，注入同一模型、路径规则和钩子服务
5. 再创建含 `explore` 的生产工具表，交给循环和三端

生产循环只走三参 `next`，可见工具以本轮列表为准，不依赖适配器构造时的旧工具表。旧的 `DefaultTools.create(services, catalog)` 保留给测试；未注入探索工具时不注册 `explore`。`RuntimeAssembler` 不把主会话 `ToolContext` 直接交给子循环。子循环必须注入与主循环同一份 `HookService`。

## 8. 图片和 PDF 读取

### 8.1 类型识别

```java
public enum MediaKind {
  TEXT, IMAGE, PDF, UNSUPPORTED
}
```

`ReadFileTool` 在通过路径规则、存在性和大小检查之后，按扩展名识别：

| 扩展名 | 种类 |
| --- | --- |
| `png`、`jpg`、`jpeg`、`gif`、`webp` | `IMAGE` |
| `pdf` | `PDF` |
| 其他 | 先按现有 UTF-8 文本读取；若解码失败，返回明确错误，不把二进制写入对话 |

图片和 PDF 仍走忽略规则和敏感文件拒绝。单文件上限与现有读文件相同，默认 10 MB。超过上限时明确拒绝。

### 8.2 图片

1. 不按 UTF-8 文本分页。图片忽略 `startLine` 和 `limit`。
2. 工具结果正文只保留路径、类型和大小，例如：`Image notes.png (image/png, 12043 bytes)`。
3. 图片字节放进 `ToolResult` 的附件列表，不写入 `output`。
4. `ChatMessage.ToolResultMessage` 增加附件元数据：路径、媒体类型、大小。旧会话没有该字段时按空列表加载。会话持久化只保存这些元数据，不保存原始二进制。
5. `ReadFileTool` 不依赖 `ModelAdapter`。`ToolContext` 增加 `supportsImages`，由装配层按当前模型写入。不能看图时，`read_file` 返回明确错误：`当前模型不能看图`。本轮继续。
6. 下一次模型请求前，由注入的 `MediaAttachmentResolver` 按路径重新读取仍被允许的图片。`AgentLoop` 不自己读文件。解析失败时，把对应工具结果改成明确错误，不补二进制。
7. `ModelAdapter` 新增 `boolean supportsImages()`。`AnthropicModelAdapter` 默认返回 true；若 API 明确拒绝图片内容，映射为“当前模型不能看图”。`MockModelAdapter` 返回 true，便于测试。
8. 能看图时，对应 `tool_result.content` 写成数组：先放文本元数据，再放 image 块。不能看图的请求不得带 image 块。
9. 恢复会话后再次把含图片附件的工具结果送给模型时，若文件已不存在或已被拒绝，工具结果改为明确错误，不补二进制。

### 8.3 PDF

使用 Apache PDFBox 提取文本。提取成功后，按现有 `startLine` / `limit` 和 400 行分页规则返回，并保留 `行号|文本` 前缀。提取失败、文件损坏或加密无法读取时，返回明确错误。PDF 文本进入对话，不进入仓库结构摘要正文。图片和 PDF 都不进入 `RepoMapService` 的正文扫描。

## 9. 循环接入顺序

每一轮仍先打检查点、刷新提示、压缩，再调用模型。第四期在工具执行和收尾处插入新关口：

```mermaid
flowchart TD
  turnStart[本轮开始] --> loadHooks{hooks.json 可用?}
  loadHooks -->|损坏| failTurn[本轮失败关闭]
  loadHooks -->|可用或没有文件| toolCall[模型请求工具]
  toolCall --> preHook[匹配的 PreToolUse]
  preHook --> preOk{允许且成功?}
  preOk -->|否| denyTool[拒绝本次工具]
  preOk -->|是| runTool[executeTool]
  runTool --> testCheck{是否测试命令?}
  testCheck -->|是| recordTest[写入 TestRunStore]
  testCheck -->|否| postHook[匹配的 PostToolUse]
  recordTest --> postHook
  denyTool --> nextTool{本批是否还有工具?}
  postHook --> nextTool
  nextTool -->|是| toolCall
  nextTool -->|否| moreModel{本轮是否继续请求模型?}
  moreModel -->|是| toolCall
  moreModel -->|否| stopHook[Stop]
  stopHook --> finishNode[onTurnComplete]
```

`hooks.json` 在 `runTurn` 开始、检查点之后加载。损坏时保留用户消息，写入错误说明，不调用模型，不执行工具。

`PreToolUse` 发生在 `onToolStart` 之后、`executeTool` 之前。被拒绝的工具仍要写回一条错误工具结果，让模型看到原因。

## 10. 调用方影响

| 调用方 | 必须改到的点 |
| --- | --- |
| `AgentCodeCli` | 解析 `-p`、`--mode`、`--output-format`；无头分流；交互启动应用 `--mode`；改为返回退出码 |
| `CliSession` | 无头复用恢复、绑定和保存；无头不得打开交互提示 |
| `RuntimeAssembler` | 按第 7.2 节顺序装配：先模型，再探索运行器，再生产工具表。继续装配第三期服务 |
| `DefaultTools` | 注册 `explore`。`ReadFileTool` 和 `RunCommandTool` 使用新识别 |
| `AgentLoop` | 注入钩子、测试存储、本轮报告和 `MediaAttachmentResolver`；无头模式约束改写；图片附件随请求送出 |
| `TuiApp.newAgentLoop` | 每次重建循环都重新注入钩子服务、测试存储和附件解析器 |
| `AgentCodeWebServer.startTurn` / `bind` | 开轮注入同一套服务；切换工作区后按新的执行工作区重新加载钩子 |
| `ToolContext` | 增加 `headless`、`supportsImages`、`turnReport`。全部 `withXxx` 拷贝新字段 |
| `ToolResult` | 增加附件列表。旧的 `ok` / `error` / `awaitUser` 工厂保持可用 |
| `AskUserTool` | 无头不暂停本轮 |
| `FileReviewService` | 不改管道顺序。只接受新的审查提示策略 |
| `TuiApp` | 展示最近一次测试结果和探索开始/结束。交互 Diff 确认不变 |
| `AgentCodeWebServer` / `app.js` | 追踪增加 `test_result`、`explore_start`、`explore_end` |
| `AnthropicModelAdapter` | 按需发送 image 块；`supportsImages` |
| `MockModelAdapter` | 声明能看图，便于无网测试 |
| `SessionStore` | 持久化图片附件元数据，不写二进制 |
| `ConsolePermissionPrompt` | 不传 `-p` 时保持第三期无控制台行为 |
| 旧测试构造 | 未注入钩子、测试存储或无头标记时，保持第三期行为 |

`ToolContext` 现有构造器把 `headless` 置为 false，`supportsImages` 置为 false，`turnReport` 置为空实现。生产无头路径必须显式打开 `headless`。生产装配必须按当前模型写入 `supportsImages`。

无头 `EDIT_TURN` 的模式约束改为：`当前是本轮允许编辑。可以改文件和跑命令。无头编辑已跳过 Diff 确认，落盘前仍复核磁盘内容。` 交互式 `EDIT_TURN` 仍使用“仍确认每一次 Diff”。

## 11. 失败策略

| 情况 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- |
| 无头缺少任务、终端空等、界面冲突、参数无法识别 | 说明原因，退出 2，不进入循环 | 否 |
| 无头下需要人批准的操作 | 本次拒绝，原因和下一步回给模型；标准输出或 JSON 带拒绝摘要 | 是，除非模型随后结束 |
| 无头下 `ask_user` | 立即返回无法提问 | 是 |
| 无头模型失败、取消、步数上限、忽略文件损坏、钩子文件损坏 | 说明原因，退出 1；已产生的会话仍保存 | 否 |
| 无头默认模式拒绝改文件，但已给出最终说明 | 退出 0，并附拒绝摘要 | 本轮已结束 |
| 无头编辑跳过 Diff 后，磁盘内容已变 | 拒绝写入，说明需要重新读取后再改 | 是 |
| 测试失败 | 展示摘要和退出码 | 是 |
| `PreToolUse` 拒绝、失败或超时 | 本次工具不执行，也不跑对应后置钩子 | 是 |
| 钩子需要危险确认、网络或外部路径 | 钩子失败关闭，不弹审批 | 视发生时机而定 |
| `PostToolUse` 或 `Stop` 失败 | 保留已完成结果，并记录钩子失败 | 是 |
| 只读探索失败 | 主会话收到失败原因 | 是 |
| 图片或 PDF 无法解析，或图片超过 10 MB | 明确错误，不写二进制 | 是 |
| 当前模型不能看图 | 说明该模型不能看图 | 是 |
| 某个 MCP 服务器失败 | 原因写到标准错误或原有界面 | 是 |

## 12. 实现顺序

按依赖从底向上，不要五项同时改入口。

| 步骤 | 内容 | 完成标志 |
| --- | --- | --- |
| 1 | P4-03：无头参数、失败关闭提示、输出和退出码、`ask_user` 不挂起、`--mode edit` 跳过 Diff 但仍复核磁盘 | `agentcode -p` 能问答退出；默认模式不能改文件；`edit` 能改文件并提示跳过 Diff；提问不停住 |
| 2 | P4-04：测试识别、摘要、三端展示和无头 `tests` | `mvn test` 能看到通过或失败；`echo mvn test` 不被当成测试 |
| 3 | P4-02：`hooks.json`、三个时机、失败关闭和三端记录 | `PreToolUse` 能拒绝一次工具；损坏文件不静默忽略；钩子里的 `curl` 不弹审批 |
| 4 | P4-01：`explore`、只读子循环、摘要回收和三端进度 | 主会话只留摘要和路径；子任务不能改文件、提问或跑命令 |
| 5 | P4-05：图片附件、PDF 文本、模型看图能力和会话元数据 | png 不以二进制进入对话；文本型 PDF 能看到提取文字；不能看图时错误说明的是模型能力 |

每步保持可运行。前一步的测试通过后再做下一步。第 1 步就要把 `TurnReport` 和退出码接好，后面的测试结果和跳过 Diff 才能进入同一份 JSON。

## 13. 测试方案

测试走公共接口，使用临时目录和真实文件。

| 编号 | 行为 | 入口 |
| --- | --- | --- |
| T1 | `-p "任务"` 执行后返回 0，标准输出含最终文本 | `HeadlessRunner` |
| T2 | 无任务且标准输入是终端，或同时 `--web`，返回 2 | `HeadlessLaunch` |
| T3 | 默认无头模式拒绝改文件，文件保持原样，输出含拒绝摘要和下一步 | `HeadlessRunner` |
| T4 | 无头 `--mode edit` 能改工作区文件，输出含跳过 Diff 说明；磁盘在审查后被改过则拒绝写入 | `HeadlessRunner`、`FileReviewService` |
| T5 | 无头 `ask_user` 不返回 `awaitUser`，本轮继续 | `AskUserTool`、`AgentLoop` |
| T6 | `--output-format json` 可解析，且含 `deniedActions`、`tests`、`skippedDiffReview`；`isError` 与退出码一致 | `HeadlessRunner` |
| T7 | 不传 `-p` 且没有控制台时，`ConsolePermissionPrompt` 仍允许改文件一次 | `ConsolePermissionPrompt` |
| T8 | 交互 `--mode edit` 仍调用 Diff 确认提示 | `FileReviewService` |
| T9 | `mvn -q test` 识别为测试；`echo mvn test` 不是测试 | `TestCommandDetector` |
| T10 | 测试失败写入不超过 40 行摘要，本轮不中断 | `RunCommandTool`、`TestRunStore` |
| T11 | `PreToolUse` 退出 2 时，目标工具不执行，也没有对应 `PostToolUse` | `AgentLoop`、`HookService` |
| T12 | 损坏的 `hooks.json` 使本轮失败关闭 | `HookService`、`AgentLoop` |
| T13 | 钩子命令为 `curl` 或 `sh -c` 时失败关闭，不调用审批提示；工作区内 `python3 .agentcode/hooks/deny_write.py` 可以运行 | `HookService` |
| T14 | 钩子超时后进程结束，`PreToolUse` 视为失败 | `HookService` |
| T15 | `explore` 返回摘要和路径，主会话不含子任务全文搜索结果 | `ExploreTool`、`SubagentRunner` |
| T16 | 子任务不能调用 `write_file`、`ask_user`、`run_command`、`explore` 或 `mcp_*` | `SubagentRunner` |
| T17 | 探索不能读出 `.env` | `SubagentRunner` |
| T18 | 读取 png 后，工具结果不含二进制；能看图时请求带 image 块 | `ReadFileTool`、`AnthropicModelAdapter` |
| T19 | 模型不能看图时，错误说明模型能力，不是文件损坏 | `ReadFileTool` |
| T20 | 文本型 PDF 按分页返回提取文字；损坏 PDF 返回明确错误 | `ReadFileTool` |
| T21 | 超过 10 MB 的图片被拒绝 | `ReadFileTool` |
| T22 | 忽略或敏感图片、PDF 不读取 | `ReadFileTool` |
| T23 | `ToolContext.withTurnId` 之后仍保留 `headless`、`supportsImages` 和 `turnReport` | `ToolContext` |
| T24 | `agentcode -p --mode edit "任务"` 把 `--mode` 识别为选项，不把 `--mode` 当成任务文本 | `HeadlessLaunch` |
| T25 | 不传 `-p` 却写了 `--output-format json`，或不传 `-p` 却带位置参数时，退出 2 | `HeadlessLaunch` |
| T26 | 子任务读取文件时，匹配的 `PreToolUse` 仍能拒绝 | `SubagentRunner`、`HookService` |
| T27 | 无头计划模式的结果里能看到计划全文 | `HeadlessRunner` |
| T28 | 只写 `-p` 且标准输入不是终端时，从管道读取任务 | `HeadlessLaunch` |
| T29 | 全量 `mvn test` | Maven |

界面手工验收沿用产品设计第 7 节的 10 步场景。无头至少走通：问答任务成功退出、默认模式不能改文件、`--mode edit` 可以改文件、提问不会挂起。交互三端至少走通：测试结果显示、Hooks 拒绝一次工具、读取一张图片。

## 14. 风险与对策

| 风险 | 影响 | 对策 |
| --- | --- | --- |
| 无头继续使用 `ConsolePermissionPrompt` | 默认模式在无控制台时自动改文件，产品承诺落空 | `-p` 必须注入 `DenyingPermissionPrompt` |
| 无头 `--mode edit` 连落盘复核一起跳过 | 审查期间的外部修改被覆盖 | 只替换 Diff 提示，管道后半段不变 |
| 跳过 Diff 却不写运行时说明 | 脚本作者以为已经人工确认 | 运行时追加固定说明，JSON 写 `skippedDiffReview` |
| `ask_user` 仍返回 `awaitUser` | 无头进程停住 | 无头返回错误结果且不暂停 |
| 计划确认把计划正文替换掉 | 无头计划模式拿不到计划 | 无头保留计划全文到 `result` |
| 把测试识别当成自动批准 | `python -m pytest` 在无头下被悄悄执行 | 识别与审批分开；危险命令仍拒绝 |
| 用包含关系识别测试 | `echo mvn test` 被误判 | 只看第一个可执行文件名 |
| 钩子再弹一次审批 | 无头再次空等，交互出现第二层确认 | 需要确认的钩子直接失败关闭 |
| 钩子不设读取超时 | 钩子进程挂起后整轮停住 | 超时覆盖阻塞读取，超时后结束进程 |
| 用 `shouldSkip` 判断 `hooks.json` | 正式入口永远加载失败 | 由 `HookService` 直接读取 |
| 子任务复用主会话消息 | 搜索全文进入主上下文 | 子循环使用独立消息列表 |
| 子任务仍能调用 `explore` | 出现多层子代理 | 子任务工具列表去掉 `explore` |
| 图片按 UTF-8 读取 | 对话出现乱码或二进制 | 先识别 `MediaKind` |
| 会话保存图片二进制 | 会话文件膨胀，也可能写入敏感截图副本 | 只保存路径、类型和大小，请求前再读 |
| `ToolContext.withXxx` 漏拷新字段 | 同一轮后半段丢失无头标记或本轮报告 | 所有副本方法同步改 |
| 无头把流式输出打到标准输出 | 管道结果被进度污染 | 进度只写标准错误 |
| 交互路径误用无头拒绝提示 | 不传 `-p` 的旧用法被改掉 | 仅 `-p` 注入无头提示 |
| `-p` 把后续选项吃成任务文本 | `--mode edit` 失效，无头改文件失败 | `-p` 只接收非选项任务文本，其余选项单独解析 |
| 子任务不跑前置钩子 | `explore` 成为绕过 Hooks 的后门 | 子任务工具调用同样经过 `HookService` |
| 先建工具表再建模型 | `explore` 拿不到模型，或装配出两套工具表 | 先建模型，再创建探索运行器和工具表 |
| `ReadFileTool` 直接依赖模型适配器 | 工具层反向依赖模型层 | 由 `ToolContext.supportsImages` 传入看图能力 |
| 无头仍跑回合后反思 | 进程退出前再请求模型，结果流被污染 | 无头跳过反思 |
| 钩子一律按危险解释器拒绝 | 项目脚本无法运行，`PreToolUse` 永远失败 | 只对 `curl`、`sh -c` 和需要网络或外部路径的钩子失败关闭；工作区内脚本可运行 |
| 只看 `printTask != null` 判断无头 | 只写 `-p` 时进不了无头，或误把交互启动当成无头 | 以解析结果是否出现 `-p` / `--print` 为准 |

## 15. 验收标准

第四期完成需同时满足：

1. 产品设计第 7 节 10 步场景可手工走通。
2. 第 13 节自动化测试通过，全量 `mvn test` 成功。
3. 不传 `-p` 时，CLI、TUI、Web 的第三期行为和审批界面保持原样。
4. 无头默认失败关闭；只有显式 `--mode edit` 才能在无头下改工作区文件。
5. 现有会话恢复、MCP、忽略规则和敏感文件拒绝不被破坏。

本文已确认，可以按第 12 节顺序改 `src`。

## 16. 参考

- [设计规范](design-standards.md)
- [第四期产品设计方案](phase4-design.md)
- [第三期技术设计方案](phase3-technical-design.md)
- [命令行主流程](cli-main-flow.md)
- `src/main/java/com/agentcode/cli/AgentCodeCli.java`
- `src/main/java/com/agentcode/core/AgentLoop.java`
- `src/main/java/com/agentcode/permissions/ConsolePermissionPrompt.java`
- `src/main/java/com/agentcode/tools/FileReviewService.java`
- `src/main/java/com/agentcode/tools/ReadFileTool.java`
- `src/main/java/com/agentcode/tools/AskUserTool.java`

## 17. 维护记录

- 2026-12-25：建立草案 0.1。按已确认的第四期产品设计 0.5，补齐无头入口、测试结果、Hooks、只读探索和图片 / PDF 读取。
- 2026-12-25：按架构自查修订 0.2。补上 `-p` 与后续选项的解析顺序、无头计划全文、拒绝报告、子任务钩子、装配顺序、看图能力注入、附件解析器和三端循环注入点。
- 2026-12-25：复评后修订 0.3。写明 `-p` 的 `fallbackValue`、无头开关判定、位置参数边界，以及钩子脚本与 `curl` / `sh -c` 的失败关闭差别。
- 2026-12-25：再评后修订 0.4。钩子脚本必须落在当前执行工作区内；三端启动 `--mode` 都写入会话；子任务沿用看图能力。
- 2026-12-25：技术设计 0.4 确认为正式稿。开始实施顺序第 1 步：无头任务。
- 2026-12-25：P4-03 已按本文落地。界面冲突时不再先读标准输入；已指定 JSON 的参数错误仍输出 JSON。
- 2026-12-25：开始实施顺序第 2 步：结构化测试结果。`TestRunResult` 和 `TestRunStore` 放在 `tool` 包，避免 `core` 依赖 `tools`；识别仍留在 `tools.TestCommandDetector`。
- 2026-12-25：P4-04 已按本文落地。测试失败写入摘要且不改无头退出码；Web 追踪新增独立 `test_result` 事件。
- 2026-12-25：开始实施顺序第 3 步：Hooks。
- 2026-12-25：实现 Hooks 时补上两条失败策略：钩子阻塞读取必须受超时约束；计划和只读模式下钩子不得写入执行工作区。
- 2026-12-25：P4-02 已按本文落地。三端和无头注入 `HookService`；无头用加载失败标记决定退出码，不靠回答正文是否出现 `hooks.json`。
- 2026-12-25：开始实施顺序第 4 步：只读探索。`ToolContext` 增加 `hookService`，让共享工具表上的 `explore` 能把本轮钩子交给子循环。
- 2026-12-25：P4-01 已按本文落地。生产装配先建不含 `explore` 的工具表，再创建子循环和生产工具表。子循环结束不跑 `Stop`。
- 2026-12-25：开始实施顺序第 5 步：图片和 PDF 读取。
- 2026-12-25：P4-05 已按本文落地。`MediaAttachmentResolver` 接口放在 `tool` 包，实现留在 `tools`，避免循环依赖工具实现。会话只保存附件元数据。
