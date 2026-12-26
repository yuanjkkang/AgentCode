# AgentCode 第五期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.3 |
| 日期 | 2026-12-26 |
| 对应产品设计 | [phase5-design.md](phase5-design.md)（0.4 正式稿） |
| 对应计划条目 | P5-03、P6-01 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web、无头 |
| 读者 | 实现、评审、测试 |

本文把第五期产品设计落成可实现的技术方案。产品规则以 `phase5-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。技术设计确认前不得改业务代码。

## 1. 背景与目标

第四期已经接通无头、测试结果、Hooks、只读探索和媒体读取。当前缺口是：

1. 交互 CLI 的 `runUserTurn` 不捕获 `AgentLoop.runTurn` 抛出的模型异常。外层 `call()` 会把异常变成进程失败，用户失去输入入口，失败轮也可能没保存。
2. TUI 失败只追加 `Error: ...`。Web 会发布 `turn_error`，但 `app.js` 的 `addEvent` 不处理该事件，对话区不一定出现原因和下一步。
3. CLI `/model` 只能查看。TUI 和 Web 切换模型时各自 `new AnthropicModelAdapter`。
4. 模型装配散落在 `RuntimeAssembler`、`TuiApp.switchModel`、`AgentCodeWebServer.updateSettings`。没有 OpenAI 兼容适配器。
5. `--mock` 时 CLI 横幅仍打印配置里的模型名。TUI `modelName()` 也直接返回 `config.model()`。

技术目标：

1. 交互三端本轮失败后留在当前会话，展示原因和下一步，并保存已有消息。
2. CLI `/model` 与 TUI 对齐，切换后重建循环，从下一轮生效。
3. 抽出 `ModelAdapterFactory`，按协议创建 Mock、Anthropic 兼容或 OpenAI 兼容适配器。`AgentLoop` 仍只依赖 `ModelAdapter`。
4. 配置增加 `protocol` 和 `openaiSupportsImages`。未写协议时保持 Anthropic 兼容。
5. 无头继续使用同一工厂和当前协议；失败说明补上下一步，退出码仍按第四期。

非目标：评估策略、经验追踪、对外 MCP、自动探测协议、多模型路由、Gemini 原生协议、重做无头输出格式、清理 `CODEAUTO_HOME` 提示。

## 2. 设计约束

1. 复用现有分层。失败展示留在三端 Adapter。协议枚举放在 `config`。适配器和工厂放在 `model`。`AgentLoop` 不判断当前是 CLI、TUI 还是 Web，也不判断 Anthropic 还是 OpenAI。
2. 新策略走 `ModelAdapter`。禁止在循环或工具里写协议分支。
3. 领域封闭判别值用枚举。配置文件、环境变量、`/protocol` 和 Web JSON 先收成 `ModelProtocol`，界面再写出 `anthropic`、`openai`、`mock`。无法识别的值失败关闭，不回退成 Anthropic。
4. `RuntimeConfig` 新增字段后，所有 `withXxx`、`merge`、构造点和 `writeUserSettings` 必须带上全部字段。`ToolContext.withXxx` 规则不变。
5. 生产路径继续调用带可见工具列表的三参 `ModelAdapter.next`。
6. 不引入新的 HTTP 框架。OpenAI 兼容适配器复用现有 `java.net.http.HttpClient`。
7. 密钥不入库，不进失败说明，不进测试断言原文。
8. 旧公共构造器尽量保留。`RuntimeConfig` 是 record，新增字段后同步改全部构造点；测试用工厂方法给出默认协议。
9. 注释一律中文。
10. 实现顺序：先 P5-03，再 P6-01。

### 2.1 命名约定

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 协议枚举 | `ModelProtocol` | `ANTHROPIC`、`OPENAI`、`MOCK` |
| 协议原文 | 小写 | `anthropic`、`openai`、`mock` |
| 适配器工厂 | `ModelAdapterFactory` | `create(config, tools, mockFlag)` |
| OpenAI 适配器 | `OpenAiModelAdapter` | `/v1/chat/completions` |
| 失败说明 | `TurnFailureText`，放在 `core` | `reason` + `nextStep` |
| 显示名 | `ModelDisplay` | Mock 时模型显示 `mock` |
| 配置字段 | camelCase | `protocol`、`openaiSupportsImages` |
| 环境变量 | `AGENTCODE_` | `AGENTCODE_PROTOCOL`、`AGENTCODE_OPENAI_SUPPORTS_IMAGES` |
| 禁止 | 在 `AgentLoop` 或工具里判断协议或界面种类 | 协议差异停在工厂和适配器 |

### 2.2 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| CLI 本轮异常 | `runUserTurn` 不捕获，进程可能退出且本轮不保存 | 捕获后打印原因和下一步，保存会话，回到输入 |
| TUI 本轮异常 | 追加 `Error: ...` | 改为原因和下一步 |
| Web 本轮异常 | 发布 `turn_error`，前端对话区不处理 | `addEvent` 把原因和下一步写入对话 |
| CLI `/model` | 只打印 `runtime.model()` | 支持 `/model <name>`，写用户配置并重建循环 |
| 模型装配 | 三处直接 `new AnthropicModelAdapter` | 全部改走 `ModelAdapterFactory` |
| 协议配置 | 无 `protocol` 字段 | 增加枚举字段；缺省 `anthropic` |
| 看图 | Anthropic 适配器默认能看图 | OpenAI 默认不能看图，由 `openaiSupportsImages` 打开 |
| 步数上限文案 | 英文 `Reached maximum tool step limit` | 改为中文原因和下一步；无头和反思同时识别新旧文案 |
| Mock 显示 | 横幅和 TUI 可能显示配置中的真实模型名 | 走 Mock 时显示 `mock` |

## 3. 总体结构

```mermaid
flowchart TD
  ui[CLI TUI Web 无头] --> factory[ModelAdapterFactory]
  factory --> mock[MockModelAdapter]
  factory --> anthropic[AnthropicModelAdapter]
  factory --> openai[OpenAiModelAdapter]
  mock --> loop[AgentLoop]
  anthropic --> loop
  openai --> loop
  loop --> ui
  fail[模型异常] --> text[TurnFailureText]
  text --> ui
```

`AgentLoop` 继续在模型失败时抛出异常。三端和无头各自接住，再用同一份 `TurnFailureText` 生成用户可见说明。循环不负责渲染。

## 4. 配置与协议

### 4.1 `ModelProtocol`

```text
ANTHROPIC -> anthropic
OPENAI    -> openai
MOCK      -> mock
```

`fromProtocolValue` 无法识别时抛出明确错误，提示可用值是 `anthropic`、`openai`、`mock`。缺省或空白视为 `anthropic`，以兼容旧配置。

### 4.2 `RuntimeConfig`

新增：

- `ModelProtocol protocol`
- `boolean openaiSupportsImages`

`DEFAULTS` 仍是模型 `mock`。显示和装配时，`--mock`、协议 `MOCK`、模型名 `mock` 任一成立就走 Mock。

`merge` 规则：

- 覆盖层协议为空时保留底层协议。
- 文件没有 `openaiSupportsImages` 时保留底层值，规则与现有 `stripThinking` 相同。
- 其他字段保持现有合并方式。

`writeUserSettings` 写出 `protocol` 和 `openaiSupportsImages`。不把密钥写进日志。

环境变量：

- `AGENTCODE_PROTOCOL`
- `AGENTCODE_OPENAI_SUPPORTS_IMAGES`

配置文件无法识别的协议：启动失败，说明可用值。不静默改回 Anthropic。

现有 `ConfigLoader.mergeFile` 在读文件异常时会忽略并沿用底层配置。协议字段无法识别属于失败关闭，不得走这条忽略路径。实现时先单独读取并校验 `protocol`，校验失败直接抛出，再合并其他字段。

### 4.3 工厂

`ModelAdapterFactory.create(RuntimeConfig config, ToolRegistry tools, boolean mockFlag)`：

1. `mockFlag` 或协议 `MOCK` 或模型名 `mock`：返回 `MockModelAdapter`。
2. 协议 `OPENAI`：返回 `OpenAiModelAdapter`。
3. 否则返回 `AnthropicModelAdapter`。

调用方：

- `RuntimeAssembler.assemble`
- `TuiApp.switchModel`，以及随后新增的协议切换
- `AgentCodeWebServer.updateSettings`

切换后必须 `ExploreTool.bindModel`。空闲时重建 `AgentLoop`。本轮进行中不替换正在运行的循环和适配器；新配置从下一轮生效。Web 若在本轮进行中保存设置，只更新将在下一轮使用的配置和适配器，不改当前 `Conversation` 里正在跑的循环。

## 5. P5-03 三端对齐

### 5.1 失败说明

`TurnFailureText.from(Throwable error)` 返回：

- `reason`：去掉密钥后的原因
- `nextStep`：用户可执行的下一步

规则：

| 原因特征 | 下一步 |
| --- | --- |
| 未配置地址或 Key，或 401 / 403 | 检查密钥、地址和协议后再发 |
| 超时或连接失败 | 检查地址和网络后再发 |
| 其他模型失败 | 查看原因，必要时改配置或缩小任务后再发 |

说明中若出现当前配置的完整 Key，替换成已隐藏。CLI 打印两行后回到输入。TUI 追加助手条目。Web 在对话区追加失败条目，不只写进追踪 JSON。

无头把同样两行写到标准错误，退出码仍为 1。

### 5.2 CLI 本轮

`AgentCodeCli.runUserTurn` 捕获 `runTurn` 异常：

1. 打印 `TurnFailureText`
2. 尽量 `session.save()`
3. 执行现有 `endTurn` 和模式落盘
4. 回到输入循环，不向外抛出

`/model` 只查看当前显示名。`/model <name>` 由 CLI 入口处理：`CliCommands` 现在只拿到不可变的配置快照，不能自己重建循环。现有 `CliCommands.Result` 只有 `EXIT`、`HANDLED`、`NOT_COMMAND`，带不回新配置。本期把命令结果扩成可附带新 `RuntimeConfig` 的结果对象。`/model <name>` 返回新配置后，`AgentCodeCli` 替换当前配置、适配器和 `session.loop`，再写用户设置。保存失败时仍保留本次切换，并说明未能写入。`--model` 只覆盖本次启动；随后 `/model` 切换写入用户配置，与 TUI 相同。

`AgentCodeCli` 启动后把当前配置、适配器和循环放到会话可变状态。命令循环和下一轮都读这份当前状态，不再一直使用启动时的 `AssembledRuntime` 快照。否则 `/model` 切换后，下一条 `/status` 和下一轮仍会看到旧模型。

`/status` 在 P6-01 后增加协议。P5-03 先保证模式和模型可见。

### 5.3 TUI 与 Web

TUI 页眉继续显示模式和模型。走 Mock 时模型徽章为 `mock`。失败条目使用 `TurnFailureText`。

Web 会话状态已有 `mode` / `modeLabel`。配置页在 P6-01 增加协议和看图开关。`turn_error` 的 `message` 改为 `TurnFailureText.reason`，并增加 `nextStep`，不再把异常类名当作主文案。`addEvent` 处理 `turn_error`：把原因和下一步写入对话。`turn_cancelled` 写入已中断说明。

### 5.4 步数上限

`AgentLoop` 达到上限时追加：

```text
本轮达到步数上限，已停止。可缩小任务后再发。
```

`HeadlessRunner` 和 `ReflectionService` 同时识别这句和旧英文句子，避免旧会话或测试漏判。`ReflectionServiceTest` 同步改用新句子，并保留一条旧句子识别测试。

### 5.5 显示名

`ModelDisplay.modelName(config, mockFlag)`：走 Mock 时返回 `mock`，否则返回配置模型名。CLI 横幅、`/model`、TUI 页眉都用它。

## 6. P6-01 多模型

### 6.1 OpenAI 兼容请求

- 地址：`baseUrl` 去掉末尾 `/` 后拼接 `/v1/chat/completions`
- 鉴权：`Authorization: Bearer <token>`
- 流式：`stream: true`
- 工具：把可见工具写成 OpenAI tools / function 格式
- 消息：系统、用户、助手、工具结果按 OpenAI Chat Completions 映射
- 用量：读取 `prompt_tokens`、`completion_tokens`、`total_tokens`。缺失时 `ProviderUsage` 的 `source` 为 `unknown`。Web `usage_stats` 增加 `source`。前端和评估汇总在 `source` 为 `unknown` 时显示未知，不把 0 累加成真实用量
- 超时和重试：沿用 `modelTimeoutSeconds` 和 `maxRetries`

不能看图时，工具结果里的图片不写入请求，正文改为“当前模型不能看图”。已打开看图但服务端拒绝图片时，返回“看图失败，不是文件损坏。可关闭看图或更换模型。”

### 6.2 切换入口

- 协议解析放在 `command` 包，CLI 和 TUI 只负责展示结果
- CLI / TUI：`/protocol` 查看；`/protocol anthropic|openai|mock` 切换。CLI 切换后由 `AgentCodeCli` 根据命令结果里的新配置重建适配器和循环，规则与 `/model <name>` 相同
- Web：配置页选择协议，并开关 `openaiSupportsImages`
- CLI / TUI 改看图开关：改配置文件
- `/help` 列出 `/protocol` 和 `/protocol <name>`
- `--model` 仍只覆盖模型名

无法识别的 `/protocol` 参数：拒绝切换，提示三个可用值。

### 6.3 时序

```mermaid
sequenceDiagram
  participant User as 用户
  participant UI as 交互端
  participant Factory as ModelAdapterFactory
  participant Adapter as ModelAdapter
  participant Loop as AgentLoop

  User->>UI: 发送任务
  UI->>Loop: runTurn
  Loop->>Adapter: next(messages, listener, visibleTools)
  alt 成功
    Adapter-->>Loop: AgentStep
    Loop-->>UI: 本轮结束
  else 失败
    Adapter-->>Loop: 抛出异常
    Loop-->>UI: 异常
    UI->>UI: TurnFailureText 展示原因和下一步
    UI-->>User: 留在当前会话
  end
  User->>UI: /protocol openai
  UI->>Factory: 下一轮按新配置创建适配器
```

## 7. 失败策略

| 情况 | 处理 |
| --- | --- |
| 交互 CLI 本轮模型失败 | 打印原因和下一步，保存会话，回到输入 |
| TUI / Web 本轮模型失败 | 留在当前会话，展示原因和下一步 |
| 无头模型失败 | 标准错误写原因和下一步，退出 1 |
| 配置协议无法识别 | 启动失败，提示可用值。不得被配置文件读取失败后的忽略逻辑吞掉 |
| `/protocol` 参数无法识别 | 拒绝切换，提示可用值 |
| OpenAI 缺少用量 | 本轮继续，用量显示未知 |
| 不能看图 | 工具结果说明模型不能看图，本轮继续 |
| 已打开看图但服务端拒绝 | 说明看图失败，提示关闭看图或更换模型 |
| 失败说明含密钥 | 替换成已隐藏 |

## 8. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| `AgentLoop` | 只改步数上限文案；仍通过 `ModelAdapter` 调模型 |
| `RuntimeAssembler` / TUI / Web | 改为工厂创建适配器 |
| `CliCommands` / `TuiCommands` / `SlashCommandCatalog` | CLI `/model <name>`；P6-01 增加 `/protocol` |
| `HeadlessRunner` | 使用工厂；失败补下一步；识别新的步数上限文案 |
| `ReflectionService` | 识别新旧步数上限文案 |
| `ConfigLoader` / `RuntimeConfig` | 新字段、环境变量和落盘 |
| `settings.json.example` | 增加 `protocol` 和 `openaiSupportsImages` 占位，不含真实密钥 |
| Web `app.js` | 处理 `turn_error` / `turn_cancelled`；配置页增加协议和看图开关；`usage_stats.source` 为 `unknown` 时显示未知 |
| CLI 会话状态 | 启动后保存当前配置、适配器和循环，供命令和下一轮使用 |
| 现有 Anthropic 用户 | 不写 `protocol` 时行为不变 |
| 测试中的 `new RuntimeConfig(...)` | 全部补上新字段或改用带默认值的构造辅助 |

## 9. 实现顺序

1. 确认技术设计已标成正式稿。
2. P5-03：`TurnFailureText`、CLI 捕获失败并保存、TUI / Web 失败展示、CLI `/model <name>`、Mock 显示名、步数上限文案及调用方。
3. P5-03 测试和产品设计第 7 节前 6 条验收。
4. P6-01：协议枚举、配置字段、工厂、`OpenAiModelAdapter`、`/protocol`、Web 配置页、看图开关。
5. P6-01 测试和产品设计第 7 节后 4 条验收。
6. 全量 `mvn clean test`。更新产品计划。检查两份项目 Skill 是否要吸收“失败说明三端共用、模型装配走工厂”。

## 10. 测试与验收

测试通过公共接口验证行为：

1. CLI 在模型抛错后不退出，输出含下一步，随后仍能处理下一条输入。
2. TUI / Web 失败后会话仍在，对话中能看到原因和下一步。
3. CLI `/model <name>` 后，下一轮使用新模型名。
4. `--mock` 时显示名为 `mock`。
5. 未写 `protocol` 的配置仍创建 Anthropic 适配器。
6. `protocol=openai` 时创建 OpenAI 适配器；请求打到 `/v1/chat/completions`，能解析文本和工具调用。
7. 无法识别的协议在加载或 `/protocol` 时失败关闭。
8. OpenAI 默认 `supportsImages()` 为 false；打开开关后为 true。
9. 失败说明和示例配置不含完整测试密钥。
10. 无头在步数上限时仍退出 1。

手工验收按产品设计第 7 节，先 P5-03，再 P6-01。真实 OpenAI 兼容服务若本机没有可用密钥，用本地假服务验证协议映射，再用用户已配置的真实服务做一轮问答；没有真实服务时，记录未跑真实网关，不把假服务结果写成真实网关已通过。

## 11. 维护记录

- 2026-12-26：建立第五期技术设计草案 0.1。范围包括三端失败对齐、模型工厂和 OpenAI 兼容适配器。
- 2026-12-26：按架构评审修订 0.2。补齐配置协议失败关闭不被忽略、CLI 切换后的重建责任、本轮进行中不替换运行中循环、Web 失败文案去掉异常类名、协议命令放入 command 包，以及未知用量的展示。
- 2026-12-26：复评后修订 0.3。补齐 CLI 命令结果带回新配置、会话保存当前运行时状态，以及 Web 用量事件带上 `source`。
- 2026-12-26：确认第五期技术设计 0.3 为正式稿，开始按实现顺序做 P5-03。
