# AgentCode 命令行主流程

本文描述启动 `AgentCodeCli.main` 的执行路径。带 `-p` / `--print` 时进入无头任务，跑完一轮后按退出码结束。不带 `-p` 且不带 `--tui` / `--web` 时，走下面的交互循环。全屏 TUI 和 Web 工作台在 `AgentCodeCli.call()` 里提前返回。`--web` 和 `--tui` 不能同时使用，也不能和 `-p` 一起用。

入口在 `com.agentcode.cli.AgentCodeCli`。运行时装配在 `RuntimeAssembler`。会话状态在 `CliSession`。斜杠命令在 `CliCommands`。一轮用户输入的执行在 `com.agentcode.core.AgentLoop`。模型流式响应的解析在 `com.agentcode.model.AnthropicModelAdapter`。

## 1. 启动与读入

`main` 把参数交给 picocli。`call()` 先用 `HeadlessLaunch` 判定无头、交互和用法错误。用法错误退出 2。若指定 `-p`，装配运行时后交给 `HeadlessRunner`，不打开行输入。若指定 `--web`，交给 `WebLauncher` 后返回；Web 启动时再装配运行时。否则 `RuntimeAssembler.assemble` 装配共用运行时。若指定 `--tui`，启动 `TuiApp` 后返回。剩下的路径进入 `runCli`。启动时若写了 `--mode`，三端都切到该模式并写入当前会话。

`runCli` 创建 `CliSession`，清理过期会话，处理 `--resume` / `--fork`，必要时把工作区绑到会话登记的 worktree。然后打开行输入，重绑权限和五类提示，创建带检查点和计划确认的 `AgentLoop`，进入读入循环。以 `/` 开头的命令由 `CliCommands.execute` 处理完，不进入 `AgentLoop`。

```mermaid
flowchart TD
  main["AgentCodeCli.main<br/>关掉 JLine 弃用警告，把参数交给 picocli"]
  run["AgentCodeCli.call"]
  print{"指定 -p 或 --print?"}
  headless["HeadlessLaunch 解析任务<br/>HeadlessRunner 跑一轮后按退出码返回"]
  cwd["WorkspacePaths.resolveWorkingDirectory<br/>--cwd、--choose-folder，否则当前目录<br/>路径走 CanonicalPath"]
  ov["组装 CliOverrides<br/>模型、token 数、窗口和 stripThinking"]
  web{"指定 --web?"}
  webStart["WebLauncher.start<br/>内部再 RuntimeAssembler.assemble"]
  assemble["RuntimeAssembler.assemble<br/>ConfigLoader.load 后合并命令行覆盖<br/>再装配 WorkspaceServices、DefaultTools、会话 MCP 目录、模型、权限"]
  tui{"指定 --tui?"}
  tuiStart["TuiApp.run 后返回"]
  session["new CliSession<br/>默认 ASK 模式，写入系统提示"]
  clean["cleanupExpiredSessions<br/>清理 30 天前的会话，失败不阻断启动"]
  resume["resumeOrFork<br/>处理 --resume / --fork"]
  bind["bindWorkspaceIfNeeded<br/>会话绑定了 worktree 时切到该目录"]
  open["CliInputs.open<br/>优先用 JLine；建终端失败就退回 Scanner"]
  prompts["重绑权限和提示<br/>CliPermissionPrompt、Diff 审查、计划确认、敏感读取、命令审批"]
  agent["new AgentLoop<br/>挂上 ConsoleAgentListener、模式控制器、路径规则"]
  hook["setCheckpointService<br/>setPlanConfirmPrompt"]
  banner["打印模型、当前模式和隔离状态"]
  read["CliInput.readLine<br/>提示符是 [当前模式] ><br/>等待输入时 Ctrl+C 当成 /exit"]
  blank{"去掉空白后为空?"}
  cmd["CliCommands.execute"]
  exit{"Result.EXIT?"}
  handled{"Result.HANDLED?"}
  turn["runUserTurn"]
  stop["结束进程"]

  main --> run --> print
  print -->|是| headless --> stop
  print -->|否| cwd --> ov --> web
  web -->|是| webStart --> stop
  web -->|否| assemble --> tui
  tui -->|是| tuiStart --> stop
  tui -->|否| session --> clean --> resume --> bind --> open --> prompts --> agent --> hook --> banner --> read --> blank
  blank -->|是| read
  blank -->|否| cmd --> exit
  exit -->|是| stop
  exit -->|否| handled
  handled -->|是| read
  handled -->|否| turn --> read
```

配置优先级由低到高为：代码默认值、环境变量、项目 `.agentcode/settings.json`、用户 `~/.agentcode/settings.json`、命令行参数。

`RuntimeAssembler` 会创建 `WorkspaceServices`、共用的 `RepoMapService`、`SystemPromptAssembler` 和 `SessionMcpCatalog`，再用 `DefaultTools.create(services, catalog)` 注册读写、搜索、命令、网页、记忆、待办、撤销、检查点、只读 Git 和 `present_plan` 等内置工具。MCP 动态工具不进入共享注册表，每轮由会话目录按当前执行工作区提供。模型在 `--mock` 或配置为 `mock` 时使用 `MockModelAdapter`，否则使用 `AnthropicModelAdapter`。

`CliSession` 启动时用 `SystemPromptAssembler` 写入系统提示。`SessionStore.save` 按 `alreadySavedCount` 只追加新消息。会话文件位于 `~/.agentcode/projects/`。

### 1.1 一轮普通输入

普通文本进入 `runUserTurn`。本轮在 `CliTurnExecutor` 的工作线程执行。执行期间 Ctrl+C 只做协作式取消：打印“正在停止”，取消各类提示，并调用 `AgentLoop.cancel()`。等待输入时的 Ctrl+C 仍视为 `/exit`。

```mermaid
flowchart TD
  start["runUserTurn"]
  begin["ModeController.beginTurn<br/>转给 PermissionManager.beginTurn<br/>清掉上一轮临时允许的命令和编辑"]
  reload["PathRuleService.reload"]
  reset["重置五类提示的取消标记"]
  user["追加 UserMessage"]
  prep["CliTurnExecutor.prepare<br/>resetCancellation，避免提交后立刻取消被抹掉"]
  hook["接管 Ctrl+C<br/>取消提示并 turns.cancel"]
  run["工作线程 loop.runTurn"]
  endTurn["ModeController.endTurn<br/>清临时允许；EDIT_TURN 回到 ASK"]
  persist["persistMode<br/>写入 agent_mode 事件"]
  save["CliSession.save<br/>SessionStore.save 只追加新消息"]
  streamed{"本轮已经流式打印过?"}
  dump["打印最后一条 AssistantMessage"]
  done["回到读入循环"]

  start --> begin --> reload --> reset --> user --> prep --> hook --> run --> endTurn --> persist --> save --> streamed
  streamed -->|是| done
  streamed -->|否| dump --> done
```

`/new`、`/resume`、`/fork` 会重建或替换会话消息，并丢掉上一会话的网络主机授权。`/resume` 若目标会话绑定了不同 worktree，会要求用 `--resume` 重启，避免权限和工具仍指向旧目录。

## 2. AgentLoop.runTurn

`runTurn` 复制当前消息列表，记录本轮起始位置，并在已注入检查点服务时为当前工作区打点。检查点失败只记日志，不阻断本轮。随后最多循环 `maxSteps` 次，默认 128。每一步先重载路径规则并刷新系统提示，再做微压缩，必要时在第 0 步做摘要压缩，然后合并内置工具和本会话 MCP 工具，按当前模式过滤可见工具并请求模型。模型给出可结束的正文时离开循环；给出工具调用或进度时，把结果写回消息并进入下一步。确认计划并选择执行后，剩余步数重置为 `maxSteps`。

取消标记由调用方在新一轮开始前清除。`runTurn` 不再自行清除，避免提交后、循环启动前到达的取消被抹掉。循环在模型调用和工具调用之间检查该标记，然后追加 `(Interrupted)`。不会强制打断正在进行的 I/O。

```mermaid
flowchart TD
  rt["AgentLoop.runTurn<br/>复制消息列表，记录本轮起始位置"]
  ckpt["createCheckpointIfConfigured<br/>失败只记日志"]
  gate{"还没取消，且 remaining 大于 0?"}
  refresh["reload 路径规则并刷新系统提示<br/>SystemPromptAssembler 按当前执行工作区组装"]
  micro["MicroCompactService.microcompact<br/>占用达到 50% 时抹掉较早的工具输出<br/>只处理 read_file、grep_files、glob_files、list_files、run_command、web_fetch，保留最近 3 条"]
  est["TokenEstimator.compute<br/>粗估 token。60% 为 warning，80% 为 critical，95% 为 blocked"]
  crit{"这是第 0 步，且级别是 critical 或 blocked?"}
  compact["CompactService.compactWithStats<br/>系统消息和最近 8 条保留，中间历史拿去摘要"]
  persistCompact["ConsoleAgentListener.onAutoCompact<br/>写入 compact_boundary，必要时补存压缩后的消息"]
  req["requestMessages<br/>复制消息，并追加本轮模式约束，不写回会话"]
  vis["visibleTools<br/>合并内置工具和本会话 MCP 工具，再按当前模式裁剪"]
  call["ModelAdapter.next<br/>传入 messages、listener 和 visibleTools"]
  body["AnthropicModelAdapter.buildRequestBody<br/>拆出 system，拼历史，并附上本次可见工具"]
  http["sendStreaming<br/>POST 到 baseUrl/v1/messages，请求头带 x-api-key"]
  delta["parseStreamingResponse<br/>每收到一段正文就调用 onAssistantDelta，CLI 直接打印"]
  kind{"AgentStep 的类型"}
  empty{"Assistant 正文为空?"}
  nudge["追加一条 UserMessage，要求立刻继续<br/>同一轮最多 2 次"]
  progress{"kind 是 PROGRESS?"}
  more["记成进度消息，再要求模型给出下一步"]
  answer["记成 AssistantMessage"]
  calls{"有工具调用?"}
  one["取出下一个 ToolCall"]
  exec["先查共享注册表，未命中再查本会话 MCP 工具<br/>执行前再按模式拦截，然后调用 tool.run"]
  unknown["返回 ToolResult.error<br/>未知工具或当前模式不允许"]
  pipe{"工具类型"}
  write["写文件走 FileReviewService<br/>比较内容、路径权限、Diff 审查、落盘前复核、落盘、记 undo"]
  command["run_command 走敏感文件检查、authorizeCommand、沙箱执行<br/>失败后可能再问网络或外部路径"]
  other["其他工具自行做读权限或业务校验"]
  plan{"present_plan 成功?"}
  confirm["PlanConfirmPrompt.confirm<br/>确认执行则切模式并本轮继续<br/>修改或停止则结束本轮"]
  userWait{"ToolResult.awaitUser?"}
  budget["ToolResultStorage.applyBatchBudget"]
  raw{"响应里带 rawContent?"}
  rawAdd["追加 AssistantRawMessage 和工具结果<br/>thinking 块因此被原样保留"]
  pair["追加 AssistantToolCallMessage 和 ToolResultMessage"]
  limit["追加步数上限提示"]
  interrupt["追加 Interrupted"]
  fin["finishTurn<br/>调用 listener.onTurnComplete"]
  reflect["ConsoleAgentListener.onTurnComplete<br/>另起线程调用 ReflectionService.reflectIfNeeded"]
  trigger["detectTrigger<br/>本轮没有需要复盘的情况就返回空"]
  lesson["generateReflection<br/>再请求一次模型，生成复盘"]
  memory["MemoryManager.save<br/>复盘写入项目 .agentcode/reflections，经验写入 bullets"]

  rt --> ckpt --> gate
  gate -->|已取消| interrupt --> fin
  gate -->|步数用尽| limit --> fin
  gate -->|继续| refresh --> micro --> est --> crit
  crit -->|否| req
  crit -->|是| compact --> persistCompact --> req
  req --> vis --> call --> body --> http --> delta --> kind
  kind -->|AssistantStep| empty
  empty -->|是，还可以重试| nudge --> gate
  empty -->|是，重试已用完| answer --> fin
  empty -->|否| progress
  progress -->|是| more --> gate
  progress -->|否| answer --> fin
  kind -->|ToolCallsStep| calls
  calls -->|没有，且不是 PROGRESS| fin
  calls -->|没有，但是 PROGRESS| gate
  calls -->|有| one --> exec
  exec -->|找不到或不允许| unknown --> userWait
  exec -->|找到| pipe
  pipe -->|写文件| write --> plan
  pipe -->|跑命令| command --> plan
  pipe -->|其他| other --> plan
  plan -->|是| confirm
  confirm -->|继续执行| gate
  confirm -->|停止或修改| fin
  plan -->|否| userWait
  userWait -->|是| fin
  userWait -->|否| budget --> raw
  raw -->|是| rawAdd --> gate
  raw -->|否| pair --> gate
  fin --> reflect --> trigger
  trigger -->|需要复盘| lesson --> memory
```

轻量压缩只替换较早的工具输出，不调用模型。摘要压缩才会再请求一次模型。工具权限判断不在 `AgentLoop` 里。`ToolRegistry.execute` 负责查找工具、按当前模式拒绝不允许的操作，再调用 `tool.run`。

写文件工具把落盘交给 `FileReviewService`。审查拒绝、审查失败，或审查期间文件被改过，都不写文件，也不记 undo。命令工具先检查敏感文件，再合并命令、网络和外部路径授权，最后按沙箱启动。macOS 上默认隔离；其他系统保留审批并标明未隔离。

`finishTurn` 触发的反思是异步的。`runTurn` 返回后，外层才执行 `endTurn`、`persistMode` 和 `save`。

## 3. 大模型的三次调用

这条链路里会请求大模型的位置有三处。只有主循环那次返回的正文会成为给用户的回答。

```mermaid
flowchart TD
  classDef llm fill:#dbeafe,stroke:#2563eb,stroke-width:2px
  classDef final fill:#dcfce7,stroke:#16a34a,stroke-width:2px
  classDef again fill:#ffedd5,stroke:#ea580c,stroke-width:2px

  user["用户普通文本进入 runTurn"] --> maybeCompact{"第 0 步且上下文<br/>critical 或 blocked?"}

  maybeCompact -->|是| sumCall["调用 1：摘要，不是最终回答<br/>CompactService.summarizeWithModel<br/>model.next，不流式"]:::llm
  sumCall --> sumUse["只用 Assistant 正文<br/>写成 ContextSummaryMessage<br/>原文另存到工作区"]
  sumUse --> mainCall
  maybeCompact -->|否| mainCall

  mainCall["调用 2：主循环，决定是不是最终回答<br/>AnthropicModelAdapter.sendStreaming<br/>model.next，流式 POST /v1/messages<br/>只附上当前模式可见的工具"]:::llm
  mainCall --> shown["onAssistantDelta<br/>正文边到边打印到终端"]
  shown --> parse["parseStep 看 content 里有没有 tool_use"]

  parse -->|有 tool_use| tools["ToolCallsStep，不是最终回答<br/>附带文字只当进度打印"]:::again
  tools --> runTool["ToolRegistry.execute<br/>模式裁剪后 tool.run 里做权限、审查或沙箱"]
  runTool --> plan{"present_plan 成功?"}
  plan -->|是| confirm{"用户确认执行?"}
  confirm -->|是| mainCall
  confirm -->|否| stopPlan["本轮结束"]:::final
  plan -->|否| wait{"awaitUser?"}
  wait -->|是| stopWait["本轮停住，等用户下一条输入<br/>不再调模型"]:::final
  wait -->|否| writeBack["工具结果写回 messages<br/>thinking 块原样保留"]:::again
  writeBack --> mainCall

  parse -->|没有 tool_use| text{"正文形态"}
  text -->|空| retry{"已重试满 2 次?"}
  retry -->|否| nudge["追加 UserMessage：要求继续"]:::again
  nudge --> mainCall
  retry -->|是| emptyEnd["记一条空的 AssistantMessage"]:::final

  text -->|以 progress 标签开头| progress["Kind.PROGRESS，不是最终回答<br/>记进度，再要求做下一步"]:::again
  progress --> mainCall

  text -->|以 final 标签开头，或普通正文| finalStep["Kind.FINAL 或 UNSPECIFIED<br/>这才是最终回答"]:::final
  emptyEnd --> finish
  finalStep --> finish["finishTurn<br/>onAssistantMessage 只补一个换行<br/>流式内容已经打印过"]

  finish --> cli["回到 runUserTurn<br/>endTurn、persistMode、CliSession.save"]
  cli --> reflect{"detectTrigger<br/>工具失败、步数用尽，或用户表示不对?"}

  reflect -->|否| nextInput["回到提示符，等待下一句"]:::final
  reflect -->|是| reflectCall["调用 3：复盘，不是最终回答<br/>ReflectionService.generateReflection<br/>另开线程 model.next"]:::llm
  reflectCall --> saved["复盘写入 .agentcode/reflections<br/>经验写入 .agentcode/bullets<br/>终端只打一行 reflection 标题"]
  saved --> nextInput
```

| 调用 | 入口 | 是否最终回答 | 后续处理 |
|---|---|---|---|
| 摘要 | `CompactService.summarizeWithModel`，内部 `model.next(request, null, List.of())`，不流式 | 否 | 正文写成 `ContextSummaryMessage`。失败则改用启发式摘要。主循环仍会再请求一次模型 |
| 主循环 | `AnthropicModelAdapter.sendStreaming`，内部 `model.next(messages, listener, visibleTools)` | 由 `parseStep` 决定 | 有 `tool_use`，或正文是 `<progress>`：写回消息后再次请求。普通正文或 `<final>`：写入 `AssistantMessage`，`finishTurn` 结束本轮 |
| 复盘 | `ReflectionService.generateReflection`，内部 `model.next(request, null, List.of())` | 否 | 仅在 `detectTrigger` 命中时发生。复盘和经验写入项目 `.agentcode/`，不改已经打印的回答 |

`parseStep` 的判定规则：

- `content` 中存在 `tool_use`：返回 `ToolCallsStep`。伴随的文本标成 `ContentKind.PROGRESS`，不作为最终回答。响应原文保存在 `rawContent`，下一轮请求会按 `stripThinking` 决定是否保留 thinking 块。DeepSeek 配置里 `stripThinking` 为 false。
- 没有 `tool_use`，正文以 `<progress>` 开头：`Kind.PROGRESS`，记进度后继续循环。
- 没有 `tool_use`，正文以 `<final>` 开头，或是普通正文：`Kind.FINAL` 或 `Kind.UNSPECIFIED`。两者都结束本轮。
- 正文为空：追加一条催促用的 `UserMessage`，最多两次。仍然为空则写入一条空的 `AssistantMessage` 并结束。

`detectTrigger` 在本轮起始位置之后检查三种情况：工具结果带错误、最后一条助手消息包含步数上限提示、本轮用户原文包含失败或重试一类表述。都没有则返回 `NONE`，不再请求模型。

请求模型前，`AgentLoop` 会把当前模式约束追加到仅用于本次请求的消息副本。计划模式只开放读、搜、提问和 `present_plan`；只读模式不能改文件、不能跑命令。确认计划后，下一次请求会按新模式重新计算可见工具。

## 4. 流式响应怎么还原

`parseStreamingResponse` 按行读取 SSE。每次 `readLine()` 得到一行，不含换行符。不是 `data:` 开头的行、空数据、以及 `[DONE]` 都会跳过。

内容块用事件里的 `index` 对齐。`index` 从 0 开始，表示助手回复中的第几块，也是 `blocks` 和 `toolInputs` 两个列表的下标。

| 事件 | 处理 |
|---|---|
| `content_block_start` | 按 `index` 建立 `text`、`thinking` 或 `tool_use` 块。工具块的参数先收成字符串 |
| `content_block_delta` | `text_delta` 拼接正文并调用 `onAssistantDelta`；`thinking_delta` 拼接思考并调用 `onThinkingDelta`；`input_json_delta` 追加参数碎片 |
| `content_block_stop` | 把工具参数字符串解析成 JSON，写入该块的 `input` |
| `message_start` / `message_delta` | 合并 token 用量。输入和输出取较大值，缓存 token 相加 |
| `error` | 抛出 `IllegalStateException` |

拼好的 `content` 和 `usage` 再交给 `parseStep`。请求失败时，适配器会按配置重试；连接失败和 429 / 5xx 会进入重试，其他 4xx 直接失败。
