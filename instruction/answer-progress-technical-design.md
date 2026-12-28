# AgentCode 先回答并看清进度技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.5 |
| 日期 | 2026-12-28 |
| 对应产品设计 | [answer-progress-design.md](answer-progress-design.md)（0.5 正式稿） |
| 对应计划条目 | 日常可用的后续改进，不占用第七期功能条目 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web、无头。对外 MCP 的失败关闭保持现状 |
| 读者 | 实现、评审、测试 |

本文把已确认的产品设计落成可实现的技术方案。产品规则以 `answer-progress-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。

本期不改变五种模式的权限、沙箱先跑、本轮 Diff 审查、无头改前询问失败关闭，以及对外 `agentcode mcp serve` 的失败关闭。计划和只读对动态 `mcp_*` 的拒绝保持现状。

## 1. 背景与目标

这次评估问题跑了约 9 分钟、98 次工具调用后仍没有结论。根因在四处接线：

1. `AgentLoop.modeConstraint` 和三端计划确认文案仍写着“改文件仍先问路径，再确认 Diff”。模型按过期说明准备改文件。
2. 评估问题没有运行时拦截。改前询问下写文件和命令都可以执行。
3. `grep_files` 默认按普通文本匹配。模式里出现 `|` 且没有打开 `regex` 时返回空白成功，连续空搜不进入工具失败计数。
4. Web 进行中只显示“Agent 正在执行”，同一次工具拆成“工具调用”和“工具结果”两条。CLI 只在工具开始和结束各打一行，等待模型时没有“正在等待模型”。TUI 忙碌文案仍是 `Thinking...`。

技术目标：

1. 本轮用户输入判定为只要评估时，执行前拒绝写文件、命令、会改状态的工具，以及没有只读标记的动态 MCP。只读阅读工具和带 `readOnlyHint` 的 MCP 仍可调用。
2. 模式说明和计划确认文案改成减少确认打断后的现行规则。
3. 搜索没有匹配时返回明确文本。`grep_files` 连续 3 次空结果后，本轮后续 `grep_files` 直接拒绝。
4. 三端在本轮进行中显示已用时间、工具次数和当前动作。Web 把同一次工具合成一条记录。

非目标：运行中插话；扩大 Skill 发现范围；默认改成正则；自动切到只读；改变五种模式的确认时机；放宽无头和对外 MCP 的失败关闭；改变计划和只读对动态 MCP 的拒绝。

## 2. 设计约束

1. 复用现有分层。本轮目标判定放在 `mode` 包。执行拦截继续走 `ToolAccessPolicy`、`ToolRegistry` 和 `AgentLoop` 的 MCP 执行路径。搜索结果格式放在 `tools` 包。进度展示只改三端 Adapter。计划确认共用文案放在 `mode` 包，因为 Web 不走 `command` 包。
2. 不新建专用包。新增类型只有 `TurnIntent`、`TurnIntentClassifier` 和 `PlanConfirmNotes`。空搜计数放在 `AgentLoop.TurnState`。
3. 判定拿不准时按修改轮处理，避免拦住“帮我改这个文件”和“搭一个项目”。
4. 本轮目标不是新模式，不写入 `ModeController`。它只活在当前 `runTurn`。
5. 计划确认选择执行后，同一轮改为修改轮，不再套评估拦截。
6. 注释一律中文。类型名、方法名、命令和对外协议保持原样。
7. 旧监听器方法、旧 `ToolAccessPolicy.allows(mode, toolName)`、旧 `ToolContext` 构造器保留。新增能力用重载、默认方法或 `withXxx`。`ToolContext` 的每个 `withXxx` 必须复制本轮目标字段。
8. 先更新 `design-standards.md` 的模式说明和评估轮约束，再改代码。确认技术设计之前不改规范、不改 `src`。
9. 测试通过公共接口验证。不把真实 API Key 写进测试。

### 2.1 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 模式说明 | `AgentLoop.modeConstraint` 仍写旧确认规则 | 改成现行规则；评估轮追加先回答说明 |
| 计划确认文案 | CLI、TUI、Web 仍写“先问路径，再确认 Diff” | 三端改用 `PlanConfirmNotes` |
| 评估拦截 | 没有 | 新增分类器；评估轮按本文允许名单拦截 |
| 动态 MCP | `McpToolSummary` 不保存 `annotations.readOnlyHint` | 解析该标记；评估轮只放行只读标记为真的动态工具 |
| 搜索空结果 | `grep_files`、`glob_files` 返回空字符串 | 返回以“没有匹配”开头的说明 |
| 空搜计数 | 空结果算成功，并清掉连续工具失败 | 空结果仍不算工具失败；另计连续空 `grep_files` |
| 进度 | TUI 有耗时；Web 和 CLI 没有统一的等待模型提示 | 新增 `onTurnActivity`，三端展示 |
| Web 工具记录 | 调用和结果各一条 | 直播事件和刷新后的会话记录都合成一条 |

## 3. 总体结构

```mermaid
flowchart TD
  userText[本轮真实用户输入] --> classifier[TurnIntentClassifier]
  classifier --> answerTurn[评估轮]
  classifier --> workTurn[修改轮]
  answerTurn --> allowRead[允许阅读工具和只读 MCP]
  workTurn --> modePolicy[按当前模式执行]
  planMode[计划模式] --> presentPlan[仍允许 present_plan]
  planConfirm[计划确认后选择执行] --> workTurn
  grep[grep_files] --> emptyText[没有匹配时写明范围]
  emptyText --> counter[TurnState 连续空搜计数]
  counter --> blockGrep[达到 3 次后拒绝后续 grep_files]
  loop[AgentLoop] --> activity[onTurnActivity]
  activity --> cli[CLI 逐行打印]
  activity --> tui[TUI 忙碌状态]
  activity --> web[Web 当前轮摘要]
```

评估轮时序：

```mermaid
sequenceDiagram
  participant UI as CLI TUI Web
  participant Loop as AgentLoop
  participant Intent as TurnIntentClassifier
  participant Policy as ToolAccessPolicy
  participant Tool as 工具
  UI->>Loop: 用户输入
  Loop->>Intent: 用 lastRealUserTask 判定
  Intent-->>Loop: 评估轮
  Loop->>UI: 正在等待模型
  Loop->>Policy: 读文件或搜索
  Policy->>Tool: 允许执行
  Tool-->>Loop: 没有匹配或文件内容
  Loop->>Policy: 写文件或跑命令
  Policy-->>Loop: 拒绝 本轮只要评估
  Loop->>UI: 工具结果里显示未改文件
  Loop->>UI: 结论
```

## 4. 本轮目标判定

新增 `com.agentcode.mode.TurnIntent`，取值 `ANSWER` 和 `WORK`。

新增 `TurnIntentClassifier.classify(String text)`。`AgentLoop.prepareTurn` 用现有 `lastRealUserTask(messages)` 的结果调用分类器，同时写入 `TurnState.intent` 和 `currentTurnIntent`。这样会跳过空回复重试、进度续写和“验证失败。”这类内部用户消息。分类只在本轮开始做一次。`ask_user` 的回答不重新分类。

输入去掉首尾空白。空白或无法判断时返回 `WORK`。

判定顺序：

1. 去掉空白后等于“优化”，返回 `WORK`。
2. 文本同时包含提问迹象和修改迹象，返回 `WORK`。
3. 只有提问迹象、没有修改迹象，返回 `ANSWER`。
4. 其余返回 `WORK`。

提问迹象：以 `？` 或 `?` 结尾，或包含“有没有”“是否”“怎么”“如何”“为什么”“看看”“评估”“审查”“解释”“介绍”“合理”。

修改迹象：包含“改掉”“改一下”“改了”“修改”“修复”“实现”“落地”“按方案”“帮我改”“帮我修”“并改”“并修好”“并修改”“并实现”“并优化”“优化一下”“优化掉”“优化这些问题”“搭一个”“搭建”“创建”“删除”“提交”“写入”“改成”“加上”“去掉”“替换”“重构”“写一个”，或者同时包含“把”和“改”。单独出现在长句里的“优化”不算修改迹象，除非整句去掉空白后就是“优化”。“要优化的地方”“还有没有要优化”“有没有要改的地方”不含上述修改迹象，因为没有“把”和“改”同时出现，也没有列出的修改短语。

固定例子：

| 输入 | 结果 |
| --- | --- |
| 这个项目从用户体验看还有没有要优化的地方 | ANSWER |
| 还有没有要优化的地方 | ANSWER |
| 这样设计是否合理 | ANSWER |
| 这段流程怎么走 | ANSWER |
| 帮我看看问题在哪 | ANSWER |
| 优化 | WORK |
| 把过期提示改掉 | WORK |
| 按这个方案实现 | WORK |
| 帮我看看这个 bug 并修好 | WORK |
| 帮我看看这个文件并改一下 | WORK |
| 把这段改合理 | WORK |
| 有没有要改的地方 | ANSWER |
| 帮我改这个文件 | WORK |
| 搭一个项目 | WORK |

`AgentLoop.toolContext` 是最终字段，不能重新赋值。本轮意图以 `TurnState.intent` 为准。`AgentLoop` 另存 `currentTurnIntent`，供 `visibleTools()` 和 `requestMessages` 读取。每次工具调用和验证调用使用 `toolContext.withTurnId(...).withTurnIntent(state.intent)` 的副本。

计划确认返回 `EXECUTE_ASK` 或 `EXECUTE_EDIT_TURN` 时，把 `TurnState.intent` 和 `currentTurnIntent` 都改成 `WORK`。

探索子循环自己的用户消息是“探索目标：…”，按修改轮分类。子循环模式仍是只读，写入和命令继续被只读规则拒绝。

`requestMessages` 改为接收当前 `TurnState`。评估轮在模式说明后追加：本轮只要评估，先给出结论；写文件、改文件和跑命令会被拒绝。用户若要修改，需要再发一条明确要求。

## 5. 评估轮执行拦截

`ToolContext` 增加 `TurnIntent turnIntent`。旧构造器默认 `WORK`。新增 `withTurnIntent(TurnIntent)`，所有现有 `withXxx` 和 `copy` 都带上该字段。循环持有的 `toolContext` 保持装配时的值；只在单次调用副本上写入本轮意图。

`ToolAccessPolicy.allows` 增加重载 `allows(AgentMode mode, TurnIntent intent, String toolName, boolean mcpReadOnly)`。`visibleTools` 增加重载 `visibleTools(AgentMode mode, TurnIntent intent, List<ToolDefinition> tools)`。旧的两参数 `allows` 和两参数 `visibleTools` 保持，只按模式判断，计划和只读继续拒绝全部 `mcp_*`。探索子循环继续走旧方法。

`intent` 为 `WORK` 或空时，新重载的判断与现在的模式判断相同。没有 `ModeController` 时，只要本轮意图是 `ANSWER`，仍按评估允许名单拦截。

`intent` 为 `ANSWER` 时：

1. 先按当前模式拒绝。计划模式仍不能写文件和跑命令；只读模式仍不能写文件和跑命令。
2. 再按评估允许名单放行。不在名单中的工具拒绝。
3. 计划模式下，`present_plan` 仍允许，否则计划主路径走不通。
4. 以 `mcp_` 开头的动态工具，仅当 `mcpReadOnly` 为真时允许。没有 `annotations.readOnlyHint`，或该值为假，一律拒绝。
5. `list_mcp_resources`、`read_mcp_resource`、`list_mcp_prompts`、`get_mcp_prompt` 不是 `mcp_` 动态工具，按内置只读工具允许。

评估允许名单：

| 允许 | 原因 |
| --- | --- |
| `list_files`、`grep_files`、`glob_files`、`read_file` | 产品规定的阅读 |
| `git_status`、`git_diff`、`git_log` | 只读 Git |
| `checkpoint_list`、`undo_list`、`list_memory`、`todo_list` | 只读查看 |
| `list_skills`、`load_skill` | 阅读 Skill |
| `explore` | 只读探索子循环 |
| `ask_user` | 评估中向用户澄清，不改仓库 |
| 四个 MCP 辅助工具 | 阅读 MCP 资源 |
| 带 `readOnlyHint=true` 的 `mcp_*` | 产品规定只读 MCP 仍可调用 |
| 计划模式下的 `present_plan` | 计划模式保持现状 |

评估轮拒绝：`write_file`、`edit_file`、`patch_file`、`modify_file`、`run_command`、`background_tasks`、`save_memory`、`delete_memory`、`todo_create`、`todo_update`、`undo`、`undo_all`、`checkpoint_restore`、`web_search`、`web_fetch`，以及没有只读标记的 `mcp_*`。产品规定评估轮阅读只走读文件、搜索、列目录、只读 Git 和只读 MCP，因此网络阅读工具本轮不放行。计划和只读模式仍可使用 `web_search` 和 `web_fetch`。

拒绝文案固定为：`本轮只要评估，未改文件。如需修改，请再发一条明确的修改要求。`

拦截落点：

1. `AgentLoop.visibleTools()` 即使当前没有 `ModeController`，只要 `currentTurnIntent` 为 `ANSWER`，也要调用 `ToolAccessPolicy.visibleTools(mode, currentTurnIntent, tools)`。内置工具按名称判断。动态 MCP 工具必须先转成 `McpBackedTool`，把它的 `readOnly` 传给四参数 `allows`。评估轮不把拒绝名单里的工具发给模型。
2. `ToolRegistry.execute` 在现有模式检查之后，再按 `ToolContext.turnIntent` 检查内置工具。`mode` 为空时，只要 `turnIntent` 为 `ANSWER`，仍做评估拦截。内置工具的 `mcpReadOnly` 传假。
3. `AgentLoop.executeTool` 的 MCP 分支按同一重载检查，并把该 `McpBackedTool` 的 `readOnly` 传入。`mode` 为空时同样不能跳过评估拦截。
4. 拒绝仍走现有 `onToolStart` 和 `onToolResult`，用户在过程记录里看到上述文案，模型也收到同一段错误。模式本身拒绝时，仍用现有计划或只读拒绝文案。

`McpToolSummary` 增加 `readOnly`。`McpClient.listTools` 和 `McpHttpClient.listTools` 读取 `annotations.readOnlyHint`，缺省为假。`McpBackedTool` 增加 `readOnly()`，把它交给策略。旧的三参数和四参数构造器保留，缺省 `readOnly=false`。

`hookMayWriteWorkspace()` 在计划、只读或 `currentTurnIntent` 为 `ANSWER` 时返回假。评估轮把 `HookService.setAllowWorkspaceWrite(false)`。只读探索结束后按 `hookMayWriteWorkspace()` 恢复，评估轮继续保持禁写。

评估轮跳过 `maybeVerify`。改后验证会内部调用 `run_command`，而评估轮本不应改文件。

无头和交互共用同一分类器和拦截。无头改前询问本来就不能改文件，评估轮额外拒绝命令。对外 MCP Server 不走 `runTurn` 的用户消息分类，保持现有失败关闭。

TUI 和 CLI 的快捷工具由用户直接发起，不经过本轮分类，保持现状。

## 6. 模式说明和计划确认文案

`AgentLoop.modeConstraint` 改成：

| 模式 | 说明 |
| --- | --- |
| 改前询问 | 可以改文件和跑命令。工作区内改文件直接写入，本轮结束后集中审查 Diff。已隔离且沙箱能关住的非删除、非已知联网命令直接跑；删除、联网和外部路径仍询问 |
| 本轮允许编辑，交互 | 与改前询问相同，本轮结束不强制审查 Diff |
| 本轮允许编辑，无头 | 保持现有“无头编辑已跳过 Diff 确认，落盘前仍复核磁盘内容” |
| 全部询问、计划、只读 | 保持现有说明 |

新增 `com.agentcode.mode.PlanConfirmNotes`，提供三端共用的计划确认说明：

- 选确认并开始执行后，按改前询问执行：工作区内改文件直接写入，本轮结束后集中审查 Diff。
- 选确认并本轮允许编辑后，本轮结束不强制审查 Diff。
- 删除、联网和外部路径仍会询问。

Web 的 `plan-confirm-note`、TUI 计划确认面板、`ConsolePlanConfirmPrompt` 都改为使用这一份文案。

## 7. 搜索空结果和空转

`GrepFilesTool` 没有匹配时返回成功结果，正文必须以 `没有匹配` 开头：

`没有匹配。pattern=<模式> path=<范围> match=text|regex`

`match=text` 且模式包含 `|`、`.*`、`\w`、`[` 或未转义的 `(` 时，追加：`当前按普通文本匹配。若要按正则搜索，请把 regex 设为 true。`

若同时有受保护路径跳过说明，跳过说明附在“没有匹配”之后，不能取代开头。

`GlobFilesTool` 没有匹配时返回：`没有匹配。pattern=<模式> path=<范围>`。不追加正则提示，也不进入空搜计数。有跳过说明时同样附在后面。

`TurnState` 增加 `consecutiveEmptyGreps`。一次 `grep_files` 成功且输出以 `没有匹配` 开头时加一；成功且有匹配时清零。工具本身出错仍走现有 `recordToolResult(false)`，不加空搜计数，也不清零。

计数达到 3 后，本轮后续 `grep_files` 在真正搜索之前返回错误：`连续 3 次文本搜索没有匹配。请先根据已读内容作答，不要继续换词搜索。`

空结果仍然 `ToolResult.ok`，因此不把现有连续工具失败策略误触发，也不改变 `SessionStrategyState` 对成功工具的计数。被拒绝的后续搜索是错误，计入工具失败。

## 8. 进行中进度

`AgentLoopListener` 增加默认方法：

```java
default void onTurnActivity(String phase, String detail, int toolCalls, long elapsedMillis) {}
```

`phase` 只取 `waiting_model`、`running_tool`、`compacting`。`detail` 在等待模型时为空，在执行工具时是工具名，在压缩时是 `compact`。`toolCalls` 在工具开始时加一。

`AgentLoop` 在调用模型前发出 `waiting_model`。同时安排一次 3 秒后的进度通知；模型已返回或本轮已取消则不再发第二次等待通知。定时通知只调用监听器，不调用模型，也不使用 `Future.cancel(true)`。工具开始时发 `running_tool`。工具结束且本轮还要继续时，当前动作回到 `waiting_model`。只有完整摘要压缩真正开始时发 `compacting`；每步微压缩不改当前动作。本轮结束或取消后不再发送活动事件。

三端当前动作文案固定为：

- 正在等待模型
- 正在执行 `<工具名>`
- 正在压缩上下文

展示规则：

- CLI：`ConsoleAgentListener` 和 `HeadlessAgentListener` 收到活动后打印一行：`[activity] <已用秒数>s tools=<次数> <当前动作>`。工具开始、工具结束、等待模型满 3 秒、完整压缩开始各打一行。不另做全屏状态栏。无头进度写到标准错误。
- TUI：忙碌状态改用上述三句，并带上已用时间、工具次数和当前动作。已用时间由 TUI 本地累计，超过 3 秒后继续刷新。不再显示 `Thinking...` 或 `Compressing...`。
- Web：新增 SSE 事件 `turn_activity`。当前轮摘要显示已用时间、工具次数和当前动作，替换“Agent 正在执行”。已用时间由页面本地累计。过程区把同一次工具合成一条 `details`：直播事件目前没有 `toolUseId`，按相邻且同名的 `tool_start` 与 `tool_result` 合并；刷新后按相同 `toolUseId` 合并 `assistant_tool_call` 与 `tool_result`。摘要显示工具名和进行中、成功或失败；展开后同时看到参数和输出。

停止本轮后进行中状态结束。已有取消路径和 `(Interrupted)` 保持不变。

## 9. 失败策略

| 情况 | 行为 | 调用方看到什么 |
| --- | --- | --- |
| 分类器拿不准 | 按修改轮 | 不拦截 |
| 评估轮写文件或跑命令 | 工具返回错误，不执行 | 本轮只要评估，未改文件 |
| 评估轮调用无只读标记的 `mcp_*` | 同上 | 同上 |
| 评估轮调用带只读标记的 `mcp_*` | 允许 | 正常工具结果 |
| 计划模式评估问句提交计划 | 允许 `present_plan` | 现有计划确认 |
| 计划确认后执行 | 本轮改为修改轮 | 按现行模式确认规则 |
| 搜索没有匹配 | 成功结果，正文写没有匹配 | 过程里能看到范围 |
| 连续 3 次空 `grep_files` | 后续 `grep_files` 返回错误 | 先根据已读内容作答 |
| 搜索工具抛异常 | 现有工具失败 | 现有失败说明 |
| 等待模型超过 3 秒 | 再发送一次 `waiting_model` | 三端显示正在等待模型 |
| 用户停止 | 现有协作式取消 | `(Interrupted)` |
| 评估轮本应改后验证 | 跳过验证 | 不跑内部 `run_command` |

## 10. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| CLI / TUI / Web | 进度展示和计划确认文案 |
| 无头 `-p` | 同一分类器和拦截；进度写到标准错误 |
| `AgentLoopListener` 旧实现 | 新方法有默认空实现 |
| `ToolContext` 旧构造器和 `withXxx` | 新字段默认 `WORK`；`withXxx` 必须复制该字段 |
| `ToolAccessPolicy` 旧方法 | 两参数 `allows` 和 `visibleTools` 保持现有模式判断，探索子循环继续使用 |
| 只读和计划 | 现有拒绝规则不变；计划模式评估问句仍可 `present_plan` |
| 改前询问的修改任务 | 分类为 `WORK` 时行为不变 |
| MCP 客户端 | 开始保存 `readOnlyHint`；旧摘要缺省为非只读 |
| 对外 MCP Server | 不经过本轮用户消息分类 |
| TUI / CLI 快捷工具 | 不走本轮分类 |
| 测试 | 补分类、拦截、空搜、MCP 只读标记和文案测试；`GrepAndGlobToolTest` 的命中断言保持 |

## 11. 实现顺序

1. 用户确认本文后，先更新 `design-standards.md`：模式说明必须与现行确认规则一致；评估轮由运行时拦截写入和命令。
2. 新增 `TurnIntent` 和 `TurnIntentClassifier`，补分类测试。
3. `ToolContext` 增加本轮意图；`ToolAccessPolicy` 增加评估轮重载；`visibleTools`、`ToolRegistry` 和 `AgentLoop` 接入拦截；计划确认后改回修改轮。意图只写在 `TurnState`、`currentTurnIntent` 和单次调用副本上。
4. MCP 列表解析 `readOnlyHint`，评估轮按该标记放行。
5. 改 `modeConstraint` 和三端计划确认文案。
6. `GrepFilesTool`、`GlobFilesTool` 返回没有匹配；`AgentLoop` 接入连续空搜拒绝。
7. 增加 `onTurnActivity`，接通 CLI、TUI、Web。
8. Web 合并同一次工具记录。
9. 跑全量 `mvn clean test`。

## 12. 测试

| 编号 | 验收 | 落点 |
| --- | --- | --- |
| T1 | 示例评估句判为 `ANSWER`，示例修改句判为 `WORK`，包括“帮我看看这个文件并改一下”“把这段改合理”；“有没有要改的地方”仍为 `ANSWER` | `TurnIntentClassifier` |
| T2 | 评估轮调用写文件或 `run_command` 返回拒绝，文件不变，过程里能看到拒绝文案 | `AgentLoop` |
| T3 | “帮我改这个文件”和“搭一个项目”不拦截写入 | `TurnIntentClassifier`、`AgentLoop` |
| T4 | 计划确认选择执行后，同一轮可以按修改轮调用写工具 | `AgentLoop` |
| T5 | 计划模式下的评估问句仍可调用 `present_plan` | `ToolAccessPolicy`、`AgentLoop` |
| T6 | 改前询问模式说明不再包含“改文件仍先问路径，再确认 Diff” | `AgentLoop` |
| T7 | 三端计划确认文案一致，并包含本轮结束后集中审查 | `PlanConfirmNotes`、CLI、TUI、Web |
| T8 | 带 `|` 的普通搜索没有匹配时，返回没有匹配和正则提示 | `GrepFilesTool` |
| T9 | 连续 3 次空 `grep_files` 后，第 4 次被拒绝；中间有匹配则计数清零 | `AgentLoop` |
| T10 | `glob_files` 没有匹配时返回没有匹配，且不增加空搜计数 | `GlobFilesTool`、`AgentLoop` |
| T11 | 评估轮拒绝无只读标记的 `mcp_*`；`readOnlyHint=true` 的动态工具和 `read_mcp_resource` 仍允许 | `ToolAccessPolicy`、MCP 列表解析 |
| T12 | 评估轮拒绝 `web_search` 和 `web_fetch`；只读模式仍允许 | `ToolAccessPolicy` |
| T13 | 活动事件包含等待模型、执行工具和工具次数 | `AgentLoop`、CLI listener |
| T14 | Web 同一次工具只渲染一条记录，刷新后仍是一条 | Web 前端 |
| T15 | 只读、计划、无头改前询问的原有拒绝测试仍通过 | 现有测试 |
| T16 | 全量 `mvn clean test` 通过 | Maven |

## 13. 评审记录

- 0.1：按正式稿 0.5 写接线。评估轮复用只读工具集合；拿不准按修改轮；动态 MCP 因没有只读标记而整类拒绝；计划确认后改回修改轮；空搜只计 `grep_files`。
- 0.2：评审后改回产品约定。动态 MCP 按 `readOnlyHint` 放行只读调用；补上“并改一下”这类修改迹象；计划模式仍允许 `present_plan`；评估轮不放行网络阅读工具；写明分类输入、拦截落点、`ToolContext` 复制、空结果前缀、跳过改后验证、三端进度文案和 Web 刷新后合并。
- 0.3：复评修正接线。`AgentLoop.toolContext` 不能重新赋值，本轮意图改记在 `TurnState`、`currentTurnIntent` 和单次调用副本上；补上 `visibleTools` 重载和 `McpBackedTool.readOnly()`；更正四参数判断说明；Web 直播合并按相邻同名，刷新后按 `toolUseId`。
- 0.4：复评补上“把”和“改”同时出现视为修改；没有模式控制器时评估轮仍裁剪可见工具；钩子禁写跟随本轮意图；工具结束后当前动作回到正在等待模型。
- 0.5：复评补上 `ToolRegistry` 和 MCP 执行路径在 `mode` 为空时仍做评估拦截，避免旧装配漏拦。
- 0.5：使用者确认，标为正式稿。
