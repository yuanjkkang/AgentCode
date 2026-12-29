# AgentCode 第十一期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.5 |
| 日期 | 2026-12-29 |
| 对应产品设计 | [phase11-design.md](phase11-design.md)（0.4 正式稿） |
| 对应计划条目 | P11-01 至 P11-07 |
| 遵循规范 | [design-standards.md](design-standards.md) |

## 1. 现状与目标

- `AgentLoop.requestMessages` 把模式、评估和交付说明作为一条 `SystemMessage` 追加在请求末尾。`AnthropicModelAdapter` 会合并到开头，`OpenAiModelAdapter` 原样放在末尾。
- `EvidenceChecker` 的路径正则没有右边界，短扩展名排在长扩展名前面。
- `GrepFilesTool` 和 `SymbolQueryTool` 只输出单行命中，循环和子任务靠解析文本记账。
- 只有整批都是 `explore` 时才并行。搜索缓存和空搜计数是 `TurnState` 上的可变字段。
- 探索子循环没有角色模型回退。`OpenAiModelAdapter` 流式请求不索取用量，也不解析缓存命中。
- Web 只在服务端渲染完整消息；`ConsoleAgentListener` 原样输出；`tui.MarkdownRenderer` 逐行替换。

目标是在不改变权限、模式和交付门禁的前提下，减少模型往返，并让同一份 Markdown 在各端正确呈现。

## 2. 设计原则与落点

1. 复用现有分层和扩展点。新能力通过默认方法、重载和 `withXxx` 加入，旧构造器保留。
2. 新增 `render` 包，放 CLI 和 TUI 共用的终端排版。它有两个调用方，放进 `tui` 会让 `cli` 依赖 `tui`。该包只做文本到文本的转换，不依赖任何界面类。
3. 耗时统计放在 `evaluation` 包。
4. 回答原文不变，呈现只发生在交互层。

| 包 | 新增或主要改动 |
| --- | --- |
| `tool` | `ToolResult` 增加附带信息；`ToolDefinition` 增加是否可并行；新增 `TurnCallScope` |
| `tools` | 新增 `SearchContextExpander`；改 `GrepFilesTool`、`SymbolQueryTool`、`ReadFileTool`、`ExploreTool` |
| `core` | 新增 `ReadOnlyBatchRunner`、`EffortPolicy`；改 `AgentLoop`、`AgentLoopListener` |
| `instructions` | 新增 `ResponseSurface`；改 `InstructionLoader`、`SystemPromptAssembler` |
| `config` / `model` / `command` | `ReasoningEffort`；`ModelCallOptions`、`EffortFallbackState`、`FallbackModelAdapter`；`EffortCommands` |
| `evaluation` | `TurnMetrics`、`TurnMetricsRecorder`、`TurnMetricsStore` |
| `render` | `TerminalMarkdownRenderer`、`MermaidTextRenderer`、`TerminalStreamRenderer` |
| `web` | `MarkdownService` 扩展；前端新增 `rich-content.js` |

## 3. 总体流程

```mermaid
flowchart TD
  start[runTurn 开始] --> prep[确定推理强度 创建统计记录器]
  prep --> req[组装请求 约束和格式引导并入开头系统消息]
  req --> model[调用模型并计时]
  model --> kind{模型返回}
  kind -->|工具调用| batch[按可并行性切分批次]
  batch --> exec[执行工具并计时]
  exec --> budget[应用结果预算]
  budget --> ev[确认上下文已送达后记阅读证据]
  ev --> req
  kind -->|最终文本| fin[补答检查 证据核对]
  fin --> done[通知监听器 保存统计]
  done --> ui[各端渲染]
```

## 4. 模块设计

### 4.1 约束消息前置（P11-01）

`requestMessages` 生成的约束文本不变，改为合并进请求副本的第一条系统消息：

- 第一条是 `SystemMessage`：替换为原文加 `\n\n## Current constraints\n` 加约束。
- 第一条不是系统消息：在最前面插入一条 `SystemMessage`。
- 只改请求副本，不写回 `state.messages`。补答请求走同一方法。

### 4.2 路径识别（P11-01）

`EvidenceChecker.PATH` 调整：

- 扩展名集合不变，长的排在前面，末尾加 `(?![\w(])` 和 `(?!\.\w)`，保证扩展名完整，且排除 `Foo.h()` 这类调用。句末的英文句号仍允许。
- 抽取前把 `scheme://...` 形式的网址替换成等长空白，保持偏移不变。
- `路径:行号` 只取路径部分。
- Mermaid 代码块和表格照常参与抽取。围栏和表格分隔符不进入路径。
- 抽出公共方法 `EvidenceChecker.findPathCandidates(text)`，返回路径、可选行号和位置，供 Web 链接化复用。

### 4.3 正则识别与默认读取量（P11-01）

- `looksLikeRegex` 增加 `\(`、`\)`、`\s`、`\d`、`\b`、`.+`。其余流程不变。
- `WorkspaceFileAccess.DEFAULT_READ_LINES` 改为 1000，新增 `DEFAULT_READ_CHARS = 40_000`。
- 未指定 `limit` 时（包括只给了 `startLine`），按两个上限中先到的一个截断，至少返回一行。字符数按带行号的输出计算，原先不超行数就整篇返回的分支也要经过这一检查。截断提示沿用现有格式。指定 `limit` 时行为不变。PDF 文本共用同一分页逻辑。

### 4.4 提示词（P11-01、P11-02、P11-03）

`InstructionLoader` 基础提示：

- 删除每轮开头调用 `todo_list` 的要求，改为依据系统提示中的待办摘要，需要明细时再查。
- 增加：互不依赖的读取放在同一次回复里；信息足够就作答。
- 增加：理解行为或调用时机时用带上下文的检索。
- 增加：至少两个互不依赖且各自需要多次阅读的范围，在同一次回复里发出多个 `explore`；小问题直接读。
- `ExploreTool.description` 同步说明可在同一批并行。

### 4.5 检索上下文（P11-02）

**参数。** 四个工具新增：

| 参数 | 类型 | 含义 |
| --- | --- | --- |
| `withContext`（别名 `with_context`） | boolean | 默认 false |
| `contextLines`（别名 `context_lines`） | integer | 前后各取行数，默认 10，范围 1 到 30。只给该参数时视为开启 |

行数超出范围，或 `withContext=false` 同时给了行数，返回工具错误。未开启时输出与现在逐字相同。没有命中、查询不支持或情报不可用时不展开，原有说明保持不变。

**`tools.SearchContextExpander`。** 输入结构化命中（路径、行号、原输出行），输出文本和实际带上下文的路径。`GrepFilesTool.Scan` 为此同时保留结构化命中。纠正说明、截断说明和跳过说明的位置不变。

- 按原命中顺序，最多展开前 20 个可展开的命中。
- 总预算 40,000 字符。先为全部单行命中和说明预留空间，再逐段加入；放不下的段及其后的段都退回单行。单行部分本身超限时一段也不展开。
- 同文件重叠或相邻的区间合并。
- 每行截到 240 字符。
- 查类型引用时跳过 `import`、`package`、`using`、`#include` 行的展开，这些行不计入 20 个名额，也不计入剩余数量。
- 所在方法：从命中行向上找最近的声明，命中本身就是声明时省略。Java、Kotlin 等花括号语言要求该声明到命中行之间花括号未闭合；Python 按缩进判断。找不到就不输出。
- 读取文件前经 `CanonicalPath` 确认仍在工作区内，并再次检查 `shouldSkip` 和 `canRead`，不经过会弹确认的 `resolveReadable`。读取失败的文件退回单行。

**输出格式。** 命中行保持各自工具的原格式，附加行一律以两个空格加 `|` 或 `>` 开头：

```text
src/a/Caller.java:42: store.save(id);
  | 所在方法 saveAfterTurn（第 38 行） void saveAfterTurn(String id) {
  |  41  if (dirty) {
  >  42  store.save(id);
  |  43  }
[其余 12 个命中未带上下文。请缩小范围，或用 read_file 单独读取。]
```

合并段内的其他命中行紧跟在首个命中行之后、上下文之前，保证按行解析的调用方仍能拿到全部命中。`GrepFilesTool.hitPaths`、`AgentLoop.recordQueryHits` 和子任务的解析都在去除首尾空白之前跳过以 `  |`、`  >` 开头的附加行，并跳过 `[` 开头的说明行。

**附带信息。** `ToolResult` 增加 `ToolResultDetails details`，旧构造器给空值：

```java
public record ToolResultDetails(List<String> contextReadPaths) {}
```

用结构化字段传递，避免文件内容伪造出“已读”标记。

**记账。**

```mermaid
sequenceDiagram
  participant Runtime as AgentLoop
  participant Tool as 检索工具
  participant Store as ToolResultStorage
  participant Ledger as EvidenceLedger
  Runtime->>Tool: withContext=true
  Tool-->>Runtime: 文本和 contextReadPaths
  Runtime->>Ledger: 先记 SEARCH 或 QUERY
  Runtime->>Store: applyBatchBudget
  Store-->>Runtime: 实际送达的结果
  alt 内容未被替换
    Runtime->>Ledger: 为 contextReadPaths 记 READ
  else 被替换成预览
    Runtime->>Runtime: 保持检索证据
  end
```

- 复用 `EvidenceKind.READ`。旧版本读到未知枚举会清空整本账，所以不新增枚举值。
- 在 `executeToolBatch` 应用预算之后升级证据，并同步 `state.readPaths`。记账早于 `appendStructuredToolResults`，保证同批结束本轮时证据已生效。比较预算前后的内容判断是否被替换。同一批里该检索之后若有成功且 `mayChangeWorkspace` 为真的调用，不升级，避免给旧内容盖上新指纹。
- 在同一位置调用默认空实现的 `AgentLoopListener.onContextRead(paths)`，与有无账本无关。子循环的 `PathCollector` 借此把路径加入引用路径和已读路径。
- `GrepFilesTool.searchKey` 加入是否展开和行数。`TurnState.searchResults` 的值改为保存完整 `ToolResult`，复用时在前面加复用说明并保留 `details`。
- `MicroCompactService` 的可清理工具加入三个查询工具。
- 类型引用提示在未开启时保持原文；开启时在原文后补充可带上下文搜索字段上的方法调用。

### 4.6 只读并行（P11-03）

**判定。** `ToolDefinition` 增加默认方法 `boolean canRunInParallel(JsonNode input, ToolContext context)`，默认 false。以下工具返回 true：`read_file`、`list_files`、`glob_files`、`grep_files`、三个查询工具、三个 Git 只读工具、`web_search`、`web_fetch`、`explore`，以及 `readOnly()` 为真的 `McpBackedTool`。

以下情况该调用单独执行：

- 输入中的 `path` 或 `file_path` 可能触发敏感读取确认（`PathRuleService.canOfferSecretRead`）。
- 该工具配置了前置或后置钩子（新增 `HookService.hasToolHooks`）。钩子可能有副作用。混合段中的 `explore` 在存在任何工具钩子时也单独执行。
- 工具不存在，或当前模式、本轮目标、交付门禁不允许该工具，交给原串行路径返回拒绝。

**调度。** `ReadOnlyBatchRunner` 把一批调用切成若干段。连续两个及以上可并行调用组成并行段，其余走原有逐个执行逻辑。整批都是 `explore` 时保留 `runExploreBatch`。

- 线程池大小 4，`explore` 另用 3 个许可限制。
- 工作线程只执行工具本身。监听器回调、记账、计数都在循环线程上按原顺序进行。
- 监听器事件成对发出：每个调用依次 `onToolStart`、`onToolResult`，`explore` 的开始和结束事件同样成对。这样 Web 的相邻配对、TUI 的进度行和子任务的 `lastInput` 都不用改。执行期间用 `onTurnActivity("running_tool", "N 个并行工具")` 报告进度。
- 建立符号情报的提示在段开始前发出一次。
- 段内有 `explore` 时，开始前关闭钩子写入，结束后恢复。
- 工作线程抛出的异常转成该调用的错误结果；`explore` 失败时沿用 `runExploreBatch` 的未完成范围说明。
- 原循环体中执行前和执行后的处理抽成两个方法，串行和并行共用，保证策略计数、失效和进度通知不遗漏。
- `PathRuleService` 把快照和编译后的规则合成一个不可变对象整体替换，并把 `reload` 串行化，避免并发时读到不一致的忽略规则。`SymbolIndexService` 已使用并发容器和不可变缓存，不改。

**搜索一致性。** 并行段里的 `grep_files` 先在工作线程上预算结果，再在循环线程上按顺序结算：

- 段内相同的键只算一次。
- 结算时若缓存命中则复用；若连续空搜已达 3 次则返回拒绝并丢弃预算结果；否则采用预算结果并更新缓存和计数。
- 段开始时已达上限的新搜索不预算；结算时若上限已被解除，当场执行。

**取消。** 尚未开始的任务检查取消标记后跳过。已开始的等待自然结束，不打断线程，线程池用 `shutdown` 关闭。随后按原有方式追加中断说明并结束本轮，这一批结果与串行中断时一样不写入会话。

```mermaid
flowchart LR
  g1[并行段 read 和 grep] --> s1[按原顺序结算]
  s1 --> w[edit 单独执行]
  w --> g2[下一个并行段]
  g2 --> s2[按原顺序结算]
```

### 4.7 推理强度（P11-03）

**配置。** `config.ReasoningEffort`：`DEFAULT`、`LOW`、`MEDIUM`、`HIGH`、`AUTO`，协议值为小写名。`RuntimeConfig` 增加 `reasoningEffort`，内部允许为空表示未设置，对外读取时空值返回 `DEFAULT`。静态 `copy` 改为实例方法并沿用当前值，`merge` 只在覆盖层设置过该字段时采用，因此用户配置里的 `default` 能覆盖项目配置。`ConfigLoader` 读写 `settings.json` 的 `reasoningEffort`，并支持环境变量 `AGENTCODE_REASONING_EFFORT`。缺省或空串视为未设置；无法识别的值抛出 `IllegalArgumentException`，消息列出可选值。

**决策。** `AgentLoop.setEffortSettings(effort, fallbackState)` 注入配置，未注入时为 `DEFAULT`。`EffortPolicy.resolve` 在每轮开始时计算：

- 固定档位原样使用。
- `AUTO`：计划模式或交付进行中用 `DEFAULT`；寒暄、`TurnIntent.ANSWER` 或 `AnswerGapChecker.shouldCheck` 为真时用 `LOW`；其余 `DEFAULT`。寒暄判断由 `AnswerGapChecker.isGreeting` 暴露现有词表。
- 子循环在 `AUTO` 下用 `LOW`。

**传递。** `ModelAdapter` 增加默认重载 `next(messages, listener, tools, ModelCallOptions)`，默认转调旧方法。

| 协议 | 请求字段 |
| --- | --- |
| OpenAI 兼容 | `"reasoning_effort": "low"` |
| Anthropic 兼容 | `"output_config": {"effort": "low"}` |
| `DEFAULT` 或 Mock | 不发送 |

**回退。** 请求带了强度字段，响应为 400 或 422，且正文包含 `reasoning`、`effort` 或 `output_config`（忽略大小写）时，去掉该字段立即重发一次，不占普通重试次数。判断放在两个适配器的发送重试循环内。是否已回退记在线程安全的 `EffortFallbackState` 中，以适配器实例和配置档位为键，随 `ModelCallOptions` 传入。状态由各端的会话对象持有，CLI 和 TUI 切换会话时换新。更换模型会重建适配器，切换档位会改变键，都会重新尝试。首次回退经新增的 `AgentLoopListener.onModelNotice` 提示，默认转给 `onProgressMessage`。

**入口。** `command.EffortCommands` 仿照 `ProtocolCommands` 处理 `/effort [default|low|medium|high|auto]`，登记到 `SlashCommandCatalog`，由 `CliCommands` 和 `TuiCommands` 接入，沿用切换协议后的保存和重建流程，TUI 在本轮进行中拒绝切换。

### 4.8 探索模型（P11-03）

- `RoleModelRegistry.exploreAdapter()`：探索角色已配置且不是会话模型时，返回 `FallbackModelAdapter(primary, fallback)`。返回的包装器在登记表内缓存。`RuntimeAssembler` 和四处 `ExploreTool.bindModel` 改用它。
- `FallbackModelAdapter` 实现全部重载，`supportsImages` 取两者的交集。主模型抛异常时发 `onModelNotice` 并改用备用模型一次。子任务的 `PathCollector` 只把 `onModelNotice` 放进 `TurnCallScope` 的提示队列。
- `/api/settings` 增加 `reasoningEffort`、`exploreModel`、`exploreModelLocked`。探索角色带有独立地址、协议或密钥时锁定，提交了不同的值时返回 400。未锁定时只替换 `roles.explore`，空串表示清除。若项目配置里有探索角色，清除时在用户配置写入 `"explore": {"useSessionModel": true}`，`RoleModelConfig` 增加对应标记，`configured()` 仍为假，合并时压过项目配置并在再次保存时保留，避免重启后又出现。请求里没有这些字段时保留原值。

**`tool.TurnCallScope`。** 每轮创建一个，通过 `ToolContext.withTurnCallScope` 传给子任务，携带配置档位、回退状态、线程安全的提示队列和子循环请求计数。所有 `withXxx` 必须复制它，`SubagentRunner.childContext` 显式继承它。主循环等待结果期间每 200 毫秒取出提示转发一次，调用结束后再取一次。串行、并行段和 `runExploreBatch` 都接入。未提供时子循环使用 `DEFAULT`。

### 4.9 用量与耗时（P11-04）

**用量。**

- OpenAI 流式请求加 `"stream_options": {"include_usage": true}`。400 或 422 且正文提到 `stream_options` 或 `include_usage` 时去掉重发，并在该适配器上记住。解析流时忽略值为 `null` 的 `usage`，避免覆盖已收到的用量。
- 缓存命中依次读取 `prompt_tokens_details.cached_tokens`、`prompt_cache_hit_tokens`、`cached_tokens`。OpenAI 的输入量已包含缓存部分，保持原值。
- 现有对空用量返回零值的行为保留给旧调用方；统计时把来源为 `unknown` 或总量为 0 的用量视为未提供。

**`TurnMetrics` 字段。** `turnId`、`endedAt`、`anchor`、`totalMillis`、`modelCalls`、`modelMillis`、`toolMillis`、`waitMillis`、`exploreModelCalls`、`inputTokens`、`outputTokens`、`cacheReadTokens`、`usageAvailable`、`effort`。

**采集。** `TurnMetricsRecorder` 由 `AgentLoop.setTurnMetricsRecorder` 注入，未注入不采集。循环只上报事件，落盘由记录器完成。CLI 和 TUI 在绑定当前会话证据账本的同一处更换记录器。压缩和反思的模型请求不计入。

- 每次 `callModel` 计一次，含补答；用量在 `reportUsage` 处累加。
- 串行工具逐个计时，并行段按墙钟计时，改后验证的命令也计入。
- 等待确认：`PermissionManager` 在调用权限和命令审批提示处累计等待时长并提供读取方法；循环用计时包装器包住 `FileReviewPrompt` 和 `SecretReadPrompt`。工具耗时扣除这段时间。计划确认、交付确认和轮末审查发生在工具之外，只计入 `waitMillis`。
- 子循环的请求次数累加到 `TurnCallScope` 的计数器，失败的探索也计入。
- `runTurn` 外包一层 `finally`，正常结束、取消和异常都落盘，早于调用方发布结束事件。没有发生模型请求的轮次不记录。

**存储。** `TurnMetricsStore` 写 `SessionStore.sessionDirectory()` 下的 `{sessionId}.metrics.json`，原子替换，最多保留最近 200 轮，读写失败只记日志。`anchor` 是本轮新增的最后一条 `AssistantMessage` 内容的摘要，用于和界面对应，避免压缩后下标错位。从后往前一一匹配，每条消息最多对应一条记录；没有锚点的记录只供 `/status` 和无头使用。分叉不复制。Web 删除会话时调用 `TurnMetricsStore.delete`。

**展示。** `TurnMetrics.display()` 生成统一文案。

- Web：`/transcript` 的两个分支都在匹配的助手消息上附加 `turnMetrics`；本轮结束后前端按现有逻辑重新加载记录。前端在该轮任一消息上找到统计就显示。统计显示在执行过程顶部；没有过程内容的轮次显示为一行简短说明。
- CLI / TUI：`/status` 追加当前档位和最近一轮统计。
- 无头：JSON 增加 `metrics` 对象，没有统计时为 `null`。

### 4.10 格式引导（P11-05）

- `instructions.ResponseSurface`：`RICH`（Web）、`TEXT`（CLI、TUI、无头）。放在 `instructions`，避免它反向依赖 `core`。`AgentLoop.setResponseSurface` 注入。
- 引导文本由静态方法 `SystemPromptAssembler.formatGuidance(surface)` 提供，在 `requestMessages` 中并入开头系统消息。这样共用同一个组装器的各端互不影响。未注入时不追加。
- 内容对应产品设计 4.5 的表格和约定：通常不超过 2 张图；图外有文字说明和依据；只画有依据的关系；引用位置写成 `路径:行号`；流程图节点文字用引号包裹；不使用 `click` 和初始化指令。`TEXT` 优先编号步骤，并注明写入文件的内容不受此限。
- 子循环提示增加“摘要用纯文字，不画图；可使用带上下文的检索”。

### 4.11 Web 呈现（P11-06）

**服务端渲染。** `MarkdownService` 增加 `commonmark-ext-task-list-items` 和 `commonmark-ext-autolink`，继续转义 HTML、过滤链接。新增 `render(markdown, Path workspace)`，遍历文本和行内代码节点，把经 `CanonicalPath` 解析后在会话工作区内、`PathRuleService.decide` 允许的普通文件包成 `<a class="file-ref" data-path data-line>`。代码块和已有链接内部不处理。存在性检查不触发敏感读取确认。只处理助手消息和进度消息，覆盖实时事件和 `/transcript`，每条最多检查 100 个候选，同一次请求内缓存结果。流式阶段不做链接化。

**流式渲染。** 为保持与最终结果一致，仍由服务端渲染。每个会话的监听器累积当前流式文本，收到助手消息、进度或工具开始时清空；`waiting_model` 会在流式中途再次发出，不作为清空条件。最多每 150 毫秒生成一次 HTML，随 `assistant_delta` 的 `renderedHtml` 下发；被节流的尾部由一个共享定时器补发一条 `delta` 为空的事件，清空时作废未发出的补发。该字段只发给订阅者，不写入轨迹和评估文件。文本超过 5 万字符后停止中途渲染。

**增量更新。** `renderTranscript` 按轮比较内容，只替换变化的轮次；流式阶段只更新流式节点。保留 `<details>` 展开状态和图的视图状态。

**前端增强。** 新增 `/rich-content.js`，用 `MutationObserver` 对插入页面的 `.md` 容器做增强，覆盖对话、过程、确认框和预览。

| 资源 | 用途 |
| --- | --- |
| `vendor/mermaid.min.js` | 图渲染，首次遇到图时加载 |
| `vendor/highlight.min.js` | 常用语言高亮 |

两者固定版本并附许可证，服务端用固定白名单提供。

**Mermaid。**

- 配置 `securityLevel: 'strict'`、`startOnLoad: false`、`htmlLabels: false`、`maxTextSize: 20000`、`maxEdges: 300`。
- 渲染前拒绝以下源码，按无法渲染处理：`%%{` 指令、开头的 YAML 头、行首或分号后的 `click`/`link`/`links`/`callback` 交互语句、HTML 媒体或链接或样式标签、`url(`、`@import`、`image-set(`，以及 `@{...}` 中的 `img` 属性。普通节点文字里的这些单词不受影响。渲染后再移除 SVG 中的链接和外部引用。
- 结果按源码缓存。渲染串行排队，失败时清理残留节点。
- 流式节点里的图只显示占位。
- “让助手修正”仅出现在最终回答，向 `#prompt` 追加请求和源码。放大查看使用独立的模态 `<dialog>`，在确认框之上也能打开。

**代码与预览。**

- 超过 2 万字符的代码块和流式中的代码块不高亮。复制使用 `navigator.clipboard`，失败时显示手动复制提示。
- `/api/files/content` 对 `.md` 文件额外返回 `renderedHtml`。`loadGitPreview` 增加排版视图和行定位；带行号打开时显示源码视图，差异视图不变。
- 预览错误在该入口映射成中文说明。

**确认框。**

- 计划确认 JSON 增加 `renderedHtml`。
- `DeliveryConfirmRequest` 增加可选 `documentPath`，保留三参构造。`document` 和 `accept` 两类由循环填入 `currentDocPath` 对应的工作区相对路径。
- Web 生成确认 JSON 时用 `WorkspaceFileService.readText` 读取并渲染文档，不弹敏感确认，返回相对路径 `documentPath`、`documentHtml` 或 `documentError`，按确认编号缓存，确认结束后清除。`accept` 类在文件不存在时不显示正文区。`body` 字段不变，CLI 和 TUI 不受影响。

### 4.12 终端呈现（P11-07）

- `render.TerminalMarkdownRenderer.render(text, width, color)` 基于 commonmark 语法树输出。字符宽度计算从 `tui.Ansi` 下沉到 `render`，`Ansi` 委托调用。
- 表格先算自然宽度，超宽时压缩最宽列并换行；每列不足 6 格时改为逐项列表。
- `MermaidTextRenderer` 解析 `flowchart`/`graph` 的节点、边、边标签和子图，以及 `sequenceDiagram` 的参与者、消息、注释和 `alt`/`opt`/`loop`/`par` 块。遇到不认识的关键结构返回空，由上层输出带类型的源码。
- `tui.MarkdownRenderer` 保留原签名并增加带宽度的重载，委托新实现。`TuiRenderer` 传入扣除缩进后的宽度；计划确认文本同样经过它。
- 输入中的终端控制字符先剔除，防止回答内容注入转义序列。

**CLI 流式。** `TerminalStreamRenderer` 缓冲到整行；表格行和 Mermaid 围栏缓冲到块结束；普通代码块逐行输出。`onAssistantMessage`、其他会输出的事件、`onTurnComplete` 以及本轮异常退出时都要冲刷缓冲。补打的未知路径和未形成结论说明沿用现有截取规则后再排版。`AgentCodeCli` 中没有流式输出时直接打印最终回答的分支也要排版。仅当 `System.console()` 存在（Java 22 及以上再检查 `isTerminal()`）且 `NO_COLOR` 为空时启用。宽度从 `CliInput` 已打开的 JLine 终端读取，不另开终端，取不到时用 100。

## 5. 失败策略

| 情况 | 处理 | 本轮 |
| --- | --- | --- |
| `contextLines` 非法 | 工具错误 | 继续 |
| 上下文读取失败 | 该文件退回单行 | 继续 |
| 并行任务异常 | 该调用错误结果 | 继续 |
| 强度或用量字段被拒 | 去掉字段重发一次 | 继续 |
| 配置文件档位非法 | 启动报错 | 不启动 |
| 探索模型失败 | 回退会话模型；再失败返回探索失败 | 继续 |
| 统计读写失败 | 记日志 | 继续 |
| 图渲染失败或超限 | 显示源码和原因 | 不涉及 |
| 前端库加载失败 | 显示源码 | 不涉及 |
| 确认文档读取失败 | 返回 `documentError` | 等待用户选择 |

## 6. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| `CliSession`、`TuiApp`、`AgentCodeWebServer`、`HeadlessRunner` | 注入档位、呈现类型、统计记录器；改用带回退的探索适配器 |
| `RuntimeAssembler` | 改用带回退的探索适配器 |
| `pom.xml` | 增加两个 commonmark 扩展依赖，版本与现有一致 |
| `RuntimeConfig` 构造处 | `ConfigLoader` 和 Web `updateSettings` 必须传递新字段 |
| `ToolContext` | 新增字段，全部复制方法同步 |
| 自行构造 `ToolResult` 的代码 | 旧构造器可用 |
| 子任务 `PathCollector` | 实现 `onContextRead` 和 `onModelNotice`，跳过附加行 |
| 对外 MCP | 自动获得新参数和新默认读取量 |
| TUI 快捷读取 | 默认读取量随之变化 |
| 现有测试 | 断言末尾系统消息、400 行截断、`todo_list` 提示、命令清单的用例需更新 |
| `instruction/web-workbench.md` | 补充图、预览和新配置项说明 |
| `CHANGELOG.md` | 记录新参数、配置项、命令、JSON 字段和默认值变化 |

## 7. 实现顺序

1. P11-01：约束前置、路径识别、正则识别、读取量、提示词。
2. P11-02：`ToolResultDetails`、上下文展开、延迟记账。
3. P11-03：并行调度、推理强度、探索回退和配置入口。
4. P11-04：用量解析、统计采集、存储和展示。
5. P11-05：格式引导。
6. P11-06：Web 渲染与交互，浏览器实测。
7. P11-07：终端渲染。

## 8. 测试方案

单元和集成测试使用临时仓库、脚本化模型和本地假 HTTP 服务。

| 编号 | 覆盖 | 对应验收 |
| --- | --- | --- |
| T1 | 两种协议请求体中约束在前，会话不落盘该约束 | 1 |
| T2 | 路径边界、长扩展名、网址、图和表格中的路径 | 2、3、21 |
| T3 | 新增正则特征；读取行数和字符上限 | 4、5 |
| T4 | 上下文展开、合并、方法识别、预算、导入行、受保护文件 | 6、8、9 |
| T5 | 证据升级与降级、缓存键、子任务回传、默认输出不变 | 6、7、10 |
| T6 | 用闩锁验证并行确实重叠；顺序、写屏障、钩子和敏感读取串行、取消 | 12 |
| T7 | 并行搜索的去重和空搜上限与串行一致 | 13 |
| T8 | 档位解析、持久化、`AUTO` 决策、请求字段、拒绝回退 | 15、16 |
| T9 | 探索回退；Web 设置保留其他角色并拒绝修改锁定项 | 14 |
| T10 | 用量与缓存解析、字段回退、统计口径、持久化、无头 JSON | 17、18、29 |
| T11 | 各呈现类型的引导文本 | 11、19、20 |
| T12 | 服务端扩展语法、文件链接、流式 HTML 不落盘、确认文档 | 22、26、27 |
| T13 | 终端表格宽度、嵌套、图转写、流式缓冲、控制字符过滤 | 28 |
| T14 | 对外 MCP 新参数；旧会话加载 | 30、31 |
| T15 | 浏览器实测流式、图交互、错误图、恶意内容、离线、预览、确认框 | 22 至 27 |
| T16 | 真实模型抽查格式和并行探索，并复测耗时 | 11、19、20、32 |
| T17 | `mvn clean test` | 33 |

## 9. 规范更新

确认后、编码前更新 `design-standards.md`：

1. 包定位增加 `render`，`evaluation` 增加每轮耗时统计的采集与保存。
2. 新增条款替代 6.17：仅有单行命中的检索只算检索证据；完整送达模型的检索上下文可记为阅读证据。
3. 只读调用可并行，结果、副作用顺序和安全检查必须与串行一致；`canRunInParallel` 默认 false。
4. 仅用于请求的系统约束放在请求开头。
5. 会话保存 Markdown 原文；呈现层不得执行其中的脚本。
6. `withXxx` 和配置复制方法必须带上新增字段。

## 10. 评审记录

- 0.1：依据产品设计 0.4 和现有接线起草。
- 0.2：评审后修订。必须改：上下文证据改用结构化字段并在预算之后记账；复用 `READ` 以兼容旧版本；带钩子的调用不并行；监听事件保持成对，兼容现有三端和子任务；回退状态按会话隔离。应该改：流式 HTML 不写入评估文件；统计用内容锚点对应轮次；CLI 缓冲需要冲刷时机。
- 0.3：复评后修订。必须改：同批后续写入会使延迟记账失真，此时不升级；附加行使用固定前缀，避免被当成命中；共享的路径规则和符号情报需要同步。应该改：失败探索的请求数也计入；锁定的探索模型原样提交不报错；补上验收记录缺失和终端宽度的处理。
- 0.4：对照现有代码复评后修订。必须改：配置要区分未设置和显式 `default`，并把静态复制方法改为实例方法；清除探索模型后不能被项目配置恢复；忽略规则的快照要整体替换；CLI 非流式的最终回答也要排版；回退提示使用独立回调，子任务才能准确转发。应该改：`ResponseSurface` 移到 `instructions` 避免反向依赖；附加行在去空白前识别；流式尾部补发；收窄 Mermaid 拦截规则；统计删除放在 Web 删除入口。复评后必须改和应该改已清零。
- 可后补：历史会话文件链接的跨请求缓存；终端对更多 Mermaid 图种的转写。
- 0.4：使用者确认，标为正式稿。开始按实现顺序开发。
- 0.5：实现后按实际代码记录偏差。`EffortFallbackState` 放在 `config`，与 `ReasoningEffort` 同包。推理强度在本轮第一次模型请求前计算，此时续做等选择已完成。串行执行的探索在结束后转发子任务提示；并行段等待期间每 200 毫秒转发一次。敏感读取判断除 `path`、`file_path` 外还检查 `filepath`、`filePath`。并行段先提交普通只读调用，再提交探索，避免等待探索许可的任务占满线程。TUI 的 `/effort` 复用切换协议后的保存和重建流程。Web 设置页只提交用户改过的档位和探索模型，避免把未设置的档位固定写进用户配置。终端渲染中，缩进代码块和 HTML 块按普通段落输出；6 列下限只作用于需要压缩的列。前端额外拦截时序图的 `properties`、`details` 语句，并在绘制前检查解析结果中的图片、链接和回调。
