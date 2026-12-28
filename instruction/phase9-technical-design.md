# AgentCode 第九期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.3 |
| 日期 | 2026-12-28 |
| 对应产品设计 | [phase9-design.md](phase9-design.md)（0.4 正式稿） |
| 对应计划条目 | 第九期：P9-01、P9-02、P9-03 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web、无头。对外 MCP 只增加只读符号查询 |
| 读者 | 实现、评审、测试 |

本文把已确认的产品设计落成可实现的技术方案。产品规则以 `phase9-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。

本期不改变五种模式的权限、沙箱先跑、本轮 Diff 审查、无头改前询问失败关闭，以及对外 MCP 写操作只认已保存允许规则。评估轮拦截、改后验证、仓库摘要裁剪、项目地图和交付阶段门禁保持现状。日常改文件不强制先查符号。

## 1. 背景与目标

第八期之后，阅读仍主要靠 `read_file`、`grep_files`、`glob_files` 和正则结构摘要。没有可查询的符号目录，也没有定义、引用、实现三类专用查询。证据化回答停在 `SystemPromptAssembler.appendEvidence`，运行时不核对结论路径。

技术目标：

1. 为当前执行工作区建立可失效、可重建的符号情报。Java 给出类型和方法的定义级结果；其他已支持源文件给出文件和类型定位。
2. 注册三个只读工具：`find_definition`、`find_references`、`find_implementations`。日常阅读、交付阅读、计划、只读、评估轮和只读探索都可以用。
3. 按会话记录仍然有效的阅读证据。结论里对不上证据的路径标成未知，用户能看见。缺证据不把本轮改成失败。

非目标：IDE 插件、语言服务器、完整调用图页面、需求单、方案完整性、设计追溯、扩大对外 MCP 写权限。

## 2. 设计约束

1. 复用现有分层。符号情报放在 `context` 包，与 `RepoMapService` 并列。阅读证据放在 `session` 包，因为它是会话状态，要恢复、分叉和切换工作区。查询工具放在 `tools` 包，实现同一 `ToolDefinition` 契约。
2. 不新增包。符号情报和阅读证据都能由现有 `context`、`session` 表达，并且至少有循环、工具、会话和三端这些调用方。
3. 扫描范围与 `RepoMapService` 相同：同一批源文件后缀、同一套 `PathRuleService`、同一套内置排除目录。敏感文件和忽略路径不进入情报。
4. 本期不接语言服务器。Java 引用和实现用仓库内扫描：引用按标识符匹配并排除定义处；实现查找 `implements` / `extends`。结果属于检索证据，行为结论仍要读文件。
5. 旧 `DefaultTools.create()`、`create(services)`、`create(services, catalog)` 保持旧工具表。生产工厂 `create(services, catalog, explore)` 同时注册三个查询工具。新增 `DefaultTools.createMcp(services)`：注册三个查询工具，不注册 `explore` 和交付工具。`McpServeServer` 改用这个工厂。
6. `WorkspaceServices` 持有共用的 `SymbolIndexService`。查询工具从这里取情报，不各自新建一份扫描器。
7. `RuntimeAssembler` 的引导工具表不能继续调用旧的 `create(services, catalog)`。它必须使用含查询工具、不含 `explore` 的工厂，再叠加会话 MCP 工具。创建 `SubagentRunner` 时把这份引导工具表传进去。不能继续让探索运行器缺省调用旧的 `DefaultTools.create()`，否则子循环看不到查询工具。
8. `ToolContext` 每个 `withXxx` 必须复制阅读证据字段。旧构造器保留，新字段缺省为空。未注入时不记录、不核对，保持旧测试行为。
9. 注释一律中文。类型名、方法名、命令和对外协议保持原样。
10. 确认技术设计之前不改规范、不改 `src`。确认后先更新 `design-standards.md`，再改代码。
11. 测试通过公共接口验证。不把真实 API Key 写进测试。

### 2.1 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 结构摘要 | `RepoMapService` 用正则抽出包、类型、方法，受 2000 token 约束 | 新增 `SymbolIndexService`，保存可查询的符号记录，不把整份目录注入提示 |
| 查找 | 模型只能 `grep_files` | 新增三个只读查询工具 |
| 失效 | 写文件或跑命令后 `RepoMapService.invalidate` | 同一批工具成功后同时失效符号情报，并使该文件旧阅读证据失效 |
| 证据 | 只有提示词要求结论、依据、未知、下一步 | 新增会话级 `EvidenceLedger`，本轮结束时核对结论路径 |
| 探索 | `RuntimeAssembler` 用 `new SubagentRunner(model, 128)`，子循环实际拿到旧工具表 | 把含查询工具的引导工具表传给 `SubagentRunner`；成功读过的路径记为探索阅读证据 |
| 工具表 | 生产工厂注册探索和交付工具；MCP 用旧工厂 | 生产工厂和 `createMcp` 都注册查询工具；旧测试工厂保持原表 |
| 模式 | 计划和只读只放行现有只读工具 | 三个查询工具进入 `READ_TOOLS` 和 `ANSWER_TOOLS` |
| 对外 MCP | 只列出 7 个只读工具 | 增加三个查询工具为 `LISTED_READ` |
| 会话 | 有 `delivery_state` 和 `.edits.json` | 新增 `{sessionId}.evidence.json`；损坏时当记录丢失，不阻断恢复 |

## 3. 总体结构

```mermaid
flowchart TD
  ui[CLI TUI Web 无头] --> loop[AgentLoop]
  loop --> tools[ToolRegistry]
  tools --> query[find_definition find_references find_implementations]
  query --> index[SymbolIndexService]
  tools --> read[read_file grep_files]
  read --> ledger[EvidenceLedger]
  query --> ledger
  loop --> check[EvidenceChecker]
  check --> ledger
  check --> ui
  index --> rules[PathRuleService]
  mcp[mcp serve] --> query
  explore[SubagentRunner] --> query
  explore --> ledger
```

一轮阅读请求的顺序：

```mermaid
sequenceDiagram
  participant UI as 交互层
  participant AgentLoop as AgentLoop
  participant Tool as 查询或阅读工具
  participant Index as SymbolIndexService
  participant Ledger as EvidenceLedger
  participant Check as EvidenceChecker

  UI->>AgentLoop: 用户询问某个方法
  AgentLoop->>Index: 需要时建立或重建情报
  Index-->>UI: 正在建立符号情报 或情报暂不可用
  AgentLoop->>Tool: find_definition 或 find_references
  Tool->>Index: 查询符号
  Index-->>Tool: 候选路径 或没有结果
  Tool->>Ledger: 记录检索证据
  AgentLoop->>Tool: read_file 读取命中文件
  Tool->>Ledger: 记录阅读证据和内容指纹
  AgentLoop->>Check: 核对本轮结论路径
  Check->>Ledger: 查看仍然有效的证据
  Check-->>UI: 对不上的路径标成未知
```

## 4. 模块边界

### 4.1 `context.SymbolIndexService`

负责：扫描当前执行工作区、生成符号记录、按内容指纹复用、失效和重建。

不负责：渲染、会话持久化、结论核对、改文件。

主要类型：

| 类型 | 职责 |
| --- | --- |
| `SymbolIndexService` | `snapshot(cwd)`、`invalidate(cwd)`、`findDefinition`、`findReferences`、`findImplementations` |
| `SymbolRecord` | 符号名、种类（类型或方法）、路径、行号、所属类型、语言 |
| `SymbolQueryResult` | 命中列表、是否截断、失败原因、是否尚未提供该类查询 |

扫描规则：

- 工作区根路径走 `CanonicalPath.resolve`。
- 忽略文件损坏时，返回失败快照，不生成看起来完整的情报。
- 单个文件读失败时跳过该文件，不让整份情报失败。
- Java 用与 `RepoMapService` 同类的类型和方法识别，并补行号。
- 其他 `RepoMapService` 已支持的源文件，用现有 `OTHER_TYPE` 规则给出文件和类型定位。
- 查询前若缓存失效或指纹变化，先重建。重建开始时通过监听器通知“正在建立符号情报”。
- 重建失败时返回失败结果。调用方退回读文件和搜索，不中断本轮。

Java 引用：在 Java 源文件中按单词边界匹配符号名，排除该符号自己的定义行。可能命中同名局部变量，因此结果只算检索证据。

Java 实现：查找 `implements 符号名` 和 `extends 符号名`。其他语言调用 `find_references` 或 `find_implementations` 时，返回“当前语言尚未提供引用查找”或“当前语言尚未提供实现查找”，并附上已有的文件和类型定位。

结果上限：单次查询最多返回 50 条。超出时截断并标明已截断。同名符号全部返回，不暗中只留一条。

### 4.2 查询工具

| 工具名 | 参数 | 成功输出 |
| --- | --- | --- |
| `find_definition` | `symbol` 必填；`path` 可选，用来缩小范围 | 每行：`种类 符号名 路径:行号` |
| `find_references` | 同上 | 每行：`路径:行号: 摘要` |
| `find_implementations` | 同上 | 每行：`类型名 路径:行号` |

共同规则：

- `symbol` 为空时返回 `symbol is required`。
- `path` 若给出，先走 `WorkspaceFileAccess.resolveReadable`。敏感或忽略路径拒绝。
- 没有结果时返回明确文本，例如：`没有找到定义。symbol=Foo 下一步：换符号名、先读相关文件，或把该处标成未知。`
- 情报失败时返回：`情报暂不可用。下一步：继续用读文件和搜索，或缩小范围后重试。`
- 查询成功后，把返回路径记入 `EvidenceLedger`，种类为检索证据。
- 这三个工具不计入连续空 `grep_files` 次数。

### 4.3 `session.EvidenceLedger`

负责：记录本会话阅读证据、判断某路径是否仍然有效、恢复、分叉、切换工作区时清空。

不负责：改写模型原文以外的界面布局、决定五种模式。

证据种类：

| 种类 | 何时写入 | 能支撑什么 |
| --- | --- | --- |
| `READ` | `read_file` 成功读到文本、PDF 文本或图片元数据 | 行为结论 |
| `SEARCH` | `grep_files` 命中某路径 | 只能作为“先看这里” |
| `QUERY` | 三个查询工具返回某路径 | 只能作为“先看这里” |
| `EXPLORE` | 只读探索成功，且该路径来自子任务成功的 `read_file`，并未列入未完成范围 | 行为结论 |
| `WRITE` | 本轮成功写入的路径 | 日常执行回报可提到该路径，不因此标未知 |

有效性：

- 每条证据保存相对路径和当时文件内容的 SHA-256。
- 核对时重新计算当前文件指纹。文件不存在或指纹变化，该条证据失效。
- `list_files` 和 `glob_files` 不写入阅读证据。
- 探索子任务里成功的 `grep_files` 或查询，只把路径交回主会话作为检索证据；只有子任务成功 `read_file` 的路径才记为 `EXPLORE`。

持久化：

- 文件：会话目录下 `{sessionId}.evidence.json`。
- 内容：路径、种类、指纹、工作区根路径。
- 写入失败只记日志，不阻断本轮。之后若记录丢失，相关路径按未知处理。
- 恢复会话时加载该文件。工作区根路径与当前执行工作区不一致，或文件损坏，视为记录丢失。
- 分叉时复制分叉当时的证据文件，之后各自写入。
- 切换执行工作区后清空内存中的证据，并停止使用旧文件。新工作区重新记录。
- 会话压缩不删除该文件。压缩后仍按文件中的记录核对；文件丢失则标未知。

### 4.4 `session.EvidenceChecker`

负责：从本轮最终助手文本中找出仓库相对路径，按产品规则标出未知路径，并生成给用户看的补记。

不负责：重新调用模型，不把整轮改成失败。

核对时机：主循环得到最终助手文本之后，先核对并生成补记，再把最终文本写入会话消息，并调用 `listener.onAssistantMessage`。不能先通知界面、再补未知路径。流式增量仍先展示模型原文；本轮结束时若有未知路径，再追加固定补记。CLI、TUI、Web 都要在本轮结束时看到这段补记。子循环不做结论核对。对外 MCP 单次工具调用不做结论核对。

何时核对，满足任一条即核对：

- 本轮是评估轮。
- 当前已在交付路径中。
- 回答里出现“结论”“依据”“未知”“下一步”之一。
- 回答引用了源文件路径，并且本轮成功执行过 `read_file`、`grep_files`、三个查询工具或 `explore`。

何时不核对：本轮不是评估轮，也不在交付路径中，回答没有上述判断用语，并且本轮没有成功执行阅读、搜索、查询或探索。日常明确操作且只回报执行结果时走这条。本轮成功写入的路径即使出现在回报里，也不因未阅读被标未知。

核对规则：

1. 抽出回答中的相对路径。只认当前工作区内、带源文件后缀或已经出现在证据账本中的路径。
2. 路径没有任何仍然有效的证据：标成未知。
3. 路径只有 `SEARCH` 或 `QUERY` 证据，而回答把它写在“依据”段，或写成已经确认的行为：标成未知，或要求改回“先看这里”。实现上，若回答已把该路径放在“未知”或“先看这里”，不再重复标未知。
4. 路径有仍然有效的 `READ` 或 `EXPLORE` 证据：可以通过行为结论核对。
5. 把未知路径追加到本轮用户可见文本末尾，格式固定为：

```text
未知路径：
- src/b/Bar.java
下一步：先读这些路径，或指定路径让我继续读。
```

6. 没有未知路径时，不追加这段。
7. 三端和无头都展示循环交出的同一份最终文本。界面不再各自改写一套核对结果。

### 4.5 循环、提示和探索

- `AgentLoop` 在写文件、撤销、恢复检查点、跑命令成功后，同时失效仓库摘要和符号情报，并把对应路径的旧阅读证据标失效。
- 系统提示继续保留现有证据化回答要求，并补充：行为结论必须有阅读证据；搜索命中只能作为“先看这里”。
- 不把整份符号情报注入每一轮提示。
- `SubagentRunner` 的子工具表包含三个查询工具。`PathCollector` 收集查询返回路径和成功读取路径。探索失败时，主会话不把该范围记为已读。
- 探索结果格式保持“摘要 + 引用路径”。主会话把其中成功读取的路径写入 `EXPLORE`。

## 5. 工具可见性与失败关闭

| 场景 | 三个查询工具 |
| --- | --- |
| 改前询问、本轮允许编辑、全部询问 | 可见、可执行 |
| 计划、只读 | 可见、可执行 |
| 评估轮 | 可见、可执行 |
| 只读探索子循环 | 可见、可执行 |
| 对外 MCP | 列入只读工具，可执行 |
| 交付文档阶段 | 可执行。它们是只读工具，不写文件 |

查询失败不升级为写权限。评估轮仍然拒绝写入和命令。

## 6. 会话、恢复与工作区

```mermaid
flowchart TD
  startTurn[开始本轮] --> loadLedger[加载本会话证据]
  loadLedger --> sameCwd{工作区是否仍是记录时的工作区}
  sameCwd -->|否| clearLedger[清空旧证据]
  sameCwd -->|是| checkFiles[按当前文件指纹判断是否仍有效]
  clearLedger --> runTools[执行查询和阅读并记录]
  checkFiles --> runTools
  runTools --> finalText[得到最终回答]
  finalText --> verify[核对路径]
  verify --> saveLedger[保存证据文件]
```

- CLI / TUI / Web 创建或恢复会话时，按会话目录加载 `EvidenceLedger`。
- 无头同样加载。没有会话目录时使用内存账本。无头标准输出和 JSON 里的最终结果，使用核对后的文本。
- 旧会话没有证据文件时，从空账本开始。上一轮若只存在于压缩前的对话里、账本中没有记录，结论引用这些路径时标成未知。

## 7. 界面与进度

- 建立或重建符号情报时，`AgentLoopListener.onProgressMessage` 发送：`正在建立符号情报`。
- 情报失败时，同一监听器发送：`情报暂不可用。下一步：继续用读文件和搜索，或缩小范围后重试。` 三端和无头共用这一句。
- 查询工具走现有工具进度。过程里能看见工具名、符号名和返回路径。
- 未知路径出现在本轮最终回答里，不新增页面。
- Web 追踪把一次查询合成一条记录，规则与现有工具记录相同。

## 8. 失败策略

| 情况 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- |
| 忽略文件损坏 | 不生成完整情报；查询返回情报暂不可用 | 继续，可改用读文件和搜索 |
| 单个源文件读失败 | 跳过该文件 | 继续 |
| 情报重建失败 | 三端看到同一句情报暂不可用 | 继续 |
| 查询没有结果 | 没有找到定义 / 引用 / 实现，并给出下一步 | 继续 |
| 同名符号 | 返回全部候选 | 继续 |
| 非 Java 的引用或实现查询 | 说明尚未提供，并给出已有定位 | 继续 |
| 点名敏感文件 | 拒绝，不返回内容 | 继续 |
| 证据文件损坏或保存失败 | 按记录丢失处理；结论路径可能被标未知 | 继续 |
| 结论引用无效路径 | 回答末尾列出未知路径和下一步 | 继续，不把本轮改成失败 |
| 探索失败 | 写明未完成范围，该范围路径不算已读 | 继续 |
| 对外 MCP 调用查询工具 | 返回查询结果或拒绝原因 | 按现有 MCP 失败关闭 |
| 旧测试未注入账本 | 不记录、不核对 | 保持旧行为 |

## 9. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| CLI / TUI / Web | 展示“正在建立符号情报”、情报失败说明、查询过程和未知路径。不新增确认界面 |
| 无头 | 可查询、可核对。标准输出、JSON 和标准错误中的最终文本都含未知路径补记 |
| `DefaultTools` 旧工厂 | `create()`、`create(services)`、`create(services, catalog)` 工具表与现在相同 |
| 生产 `DefaultTools` | `create(services, catalog, explore)` 注册三个查询工具 |
| `DefaultTools.createMcp` | 注册三个查询工具，不注册 `explore` 和交付工具 |
| `WorkspaceServices` | 新增共用 `SymbolIndexService` |
| `RuntimeAssembler` | 引导工具表改为含查询工具、不含 `explore`；`SubagentRunner` 使用这份工具表 |
| `ToolAccessPolicy` | 三个查询工具进入只读名单和评估轮名单 |
| `McpServeExposure` | 三个查询工具列为 `LISTED_READ` |
| `ToolContext` 旧构造器 | 证据账本为空，不记录、不核对 |
| `SessionStore` / 会话目录 | 新增证据文件。旧会话没有该文件时从空账本开始 |
| `SubagentRunner` | 子循环可查询；收集读取路径和查询路径 |
| `RepoMapService` / `ProjectMapService` | 行为保持现状。符号情报不替代它们 |
| 现有评估轮、计划、交付、改后验证测试 | 不调用新工具时，原断言保持不变 |

## 10. 实现顺序

按产品设计：先 P9-01，再 P9-02，最后 P9-03。确认技术设计后，先改 `design-standards.md`，再改代码。

1. **P9-01**：`SymbolIndexService`、扫描、指纹、失效、忽略和敏感文件、失败快照。先让情报可查询。
2. **P9-02**：三个查询工具、工具表、模式名单、探索子循环、MCP 暴露、进度文案。
3. **P9-03**：`EvidenceLedger`、`EvidenceChecker`、会话保存恢复分叉、工作区切换、结论补记、提示补充。

每一步都补对应测试。不调用新工具时，现有全量测试必须继续通过。

## 11. 测试方案

测试不访问真实模型接口。情报失败用损坏的忽略文件或不可读目录制造。

| 编号 | 覆盖 |
| --- | --- |
| T1 | 示例仓库能列出 Java 类型、方法和路径 |
| T2 | 修改方法签名后，再次查询看到新结果 |
| T3 | `.env` 不进入情报；点名读取仍拒绝 |
| T4 | 忽略文件损坏时，情报失败，读文件和搜索仍可用 |
| T5 | `find_definition` 命中唯一 Java 方法时返回路径和行号 |
| T6 | 同名方法返回全部候选，不丢一条 |
| T7 | 不存在的符号返回没有结果和下一步 |
| T8 | `find_references` 返回两处调用路径 |
| T9 | `find_implementations` 返回两个实现路径 |
| T10 | 非 Java 文件调用引用查询时，说明尚未提供 |
| T11 | 计划、只读、评估轮可以执行查询工具，不能借此写文件 |
| T12 | 查询没有结果不增加连续空 `grep_files` 计数 |
| T13 | 生产工具表含三个查询工具；旧工厂不含 |
| T14 | 对外 MCP 列表含三个查询工具，不含 `explore` 和交付工具 |
| T27 | 生产装配后的探索子循环能调用 `find_definition` |
| T28 | 有未知路径时，会话里保存的最终助手文本、界面最终文本和无头最终结果都含补记 |
| T15 | 成功 `read_file` 后，该路径可作为行为证据 |
| T16 | 只 `grep_files` 命中、没有阅读时，行为结论中的该路径被标未知 |
| T17 | 结论引用从未读、搜、查过的路径时，回答末尾出现未知路径和下一步 |
| T18 | 同一账本中，未变更文件的旧阅读下一轮仍有效 |
| T19 | 文件内容变化后，旧阅读失效 |
| T20 | 恢复会话后，未变更文件的证据仍可用；损坏的证据文件按丢失处理 |
| T21 | 分叉后两边证据互不影响 |
| T22 | 切换工作区后，旧工作区路径不再作为依据 |
| T23 | 探索成功读取的路径记为探索阅读证据；探索失败范围不记为已读 |
| T24 | 日常改文件并只回报写入路径时，不因未阅读把该写入路径标未知 |
| T25 | 未注入账本的旧循环测试保持原行为 |
| T26 | 全量测试通过 |

产品验收里依赖真实模型阅读质量的部分，用固定仓库夹具和 Mock 回复核对工具结果、证据账本和未知路径补记。回答是否写对业务结论，不作为单元测试的唯一判据。

## 12. 规范更新

确认技术设计后、改代码前，更新 `design-standards.md`：

1. `context` 包职责补充符号情报。`session` 包职责补充阅读证据。
2. 新增约束：`ToolContext.withXxx` 必须复制阅读证据字段。未注入时不记录、不核对。
3. 新增约束：行为结论必须有仍然有效的阅读证据。搜索命中和符号查询只算检索证据。
4. 维护记录写明日期和原因。

## 13. 评审记录

- 0.1：按已确认的第九期产品设计起草。补齐符号情报、三个查询工具、阅读证据账本、结论核对、会话恢复、MCP 暴露、失败策略、调用方影响和测试方案。
- 0.2：评审后修订。必须改：生产装配必须把含查询工具的工具表交给探索运行器；先核对并补记，再写入会话并通知界面最终文本。应该改：写明 `DefaultTools.createMcp`；`WorkspaceServices` 共用符号情报；旧 `ToolContext` 构造器保留；写清何时核对、何时不核对；流式先展示原文，结束时再追加补记。
- 0.3：复评后修订。必须改：引导工具表不能继续调用旧的 `create(services, catalog)`，否则即使传给探索运行器也没有查询工具。应该改：无头最终结果也使用核对后的文本。必须改和应该改已清零，仍待确认。
- 0.3：使用者确认，标为正式稿。开始按实现顺序开发。
