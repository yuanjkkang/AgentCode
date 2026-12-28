# AgentCode 第八期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.7 |
| 日期 | 2026-12-28 |
| 对应产品设计 | [phase8-design.md](phase8-design.md)（0.4 正式稿） |
| 对应计划条目 | 第八期：P8-01、P8-02、P8-03、P8-04 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web、无头。对外 MCP 的失败关闭保持现状 |
| 读者 | 实现、评审、测试 |

本文把已确认的产品设计落成可实现的技术方案。产品规则以 `phase8-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。

本期不改变五种模式的权限、沙箱先跑、本轮 Diff 审查、无头改前询问失败关闭，以及对外 `agentcode mcp serve` 的失败关闭。计划和只读对动态 `mcp_*` 的拒绝保持现状。评估轮拦截、改后验证和仓库摘要裁剪保持现状。日常路径不创建交付文档。

## 1. 背景与目标

当前主路径已经能读仓库、改代码、跑测试，并在只要评估时先回答。对照已确认定位，还缺四段接线：

1. 阅读仍主要靠 `grep_files` 和约 2000 token 的 `RepoMapService` 结构摘要。没有和任务相关的项目地图，也没有把并行只读探索的未完成范围写回主会话。
2. `RuntimeAssembler` 只创建一个 `ModelAdapter`。`AgentLoop` 的 `model` 字段是最终字段。探索、写方案、改代码、评审共用这一个适配器。
3. 计划模式只能提交一段实现计划。没有交付阶段、文档正式稿和写入范围。`FileReviewService` 只看路径权限和 Diff，不看当前阶段。
4. 评估轮能先回答，但系统提示没有统一要求结论、依据、未知和下一步。验收停在改后验证，没有对照产品设计验收场景收口。

技术目标：

1. 需要项目地图时，先给出与当前任务相关的模块、入口、约定和建议路径。跨模块阅读可并行只读探索，默认最多同时 3 个。仓库判断、设计判断和验收结论按证据化结构作答。
2. 用户可为探索、设计、实现、评审分别配置模型。未配置时回退当前会话模型。只配一个模型时主路径能走完。
3. 用户明确进入交付路径后，按阶段推进。产品设计未确认不写技术设计，技术设计未确认不改业务代码。口头声明不能跳过这两道确认。
4. 实现完成后，按已确认产品设计中的验收场景逐条给出通过、失败或无法自动验证。存在失败场景时不得标成完成。

非目标：重做五种模式、审批、沙箱和第七期验证；IDE 插件、Tab 补全、云端 Agent、运行中插话；通过对外 MCP 推进交付阶段；自动替用户确认正式稿；把日常改文件强制收成先写 MRD。

## 2. 设计约束

1. 复用现有分层。交付阶段、路径判定、写入范围和文档目录放在新包 `delivery`。角色模型选择放在 `model` 包。项目地图放在 `context` 包。确认界面走 Strategy + Adapter，三端只提供 Prompt。会话持久化继续走 `SessionStore` 事件，不另起一套会话格式。
2. 新增 `delivery` 包。现有 `mode` 包只负责五种模式和本轮评估目标，无法表达交付阶段、文档正式稿和写入范围。该职责至少有循环、工具注册表、文件审查管道、会话存储和三端五个调用方。
3. 路径拿不准时，本轮只询问进入交付还是日常处理，不改业务代码。不把“帮我改这个文件”收成交付。
4. 交付路径不是新模式，不写入 `ModeController`。五种模式继续决定能不能写；交付门禁再收窄可写路径。
5. 评估轮判定仍由 `TurnIntentClassifier` 负责。交付中用户只要评估时，本轮仍先回答。用户要求修订当前阶段文档时，按文档修订处理，不按评估轮拦截。
6. 注释一律中文。类型名、方法名、命令和对外协议保持原样。
7. 旧监听器方法、旧 `ToolAccessPolicy.allows`、旧 `RuntimeConfig` 构造器、旧 `ToolContext` 构造器保留。新增能力用重载、默认方法或 `withXxx`。`ToolContext` 的每个 `withXxx` 必须复制交付门禁字段。
8. 先更新 `design-standards.md` 的包定位和交付写入约束，再改代码。确认技术设计之前不改规范、不改 `src`。
9. 测试通过公共接口验证。不把真实 API Key 写进测试。示例配置只用占位符。

### 2.1 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 阅读导航 | `RepoMapService` 按任务裁剪结构摘要 | 新增 `ProjectMapService`，在需要时注入项目地图 |
| 只读探索 | `AgentLoop.runToolCalls` 顺序执行；`ExploreTool` 绑定会话模型 | 同一批连续 `explore` 最多并行 3 个；探索改用探索角色模型 |
| 模型 | `RuntimeAssembler` 创建一个适配器；`/model` 切换整会话模型 | 新增角色配置和 `RoleModelRegistry`；循环按阶段选用 |
| 路径 | 只有评估轮 / 修改轮 | 新增交付路径判定：日常、询问、进入、继续、退出 |
| 写入 | `ToolAccessPolicy` 按模式和评估轮拦截；`FileReviewService` 不看阶段 | 交付文档阶段只允许写当前阶段文档；实现前拒绝业务代码 |
| 确认 | 只有计划确认 `PlanConfirmPrompt` | 新增交付确认、路径选择、基线确认、验收收口确认 |
| 会话 | 持久化 `agent_mode`；分叉复制模式 | 新增 `delivery_state` 事件；恢复和分叉带上交付状态 |
| 提示 | 系统提示含仓库摘要和评估策略 | 追加交付阶段、角色模型、证据化回答和可写范围 |
| 对外 MCP | 只列出只读工具 | 不暴露交付工具，不推进阶段 |

## 3. 总体结构

```mermaid
flowchart TD
  ui[CLI TUI Web 无头] --> loop[AgentLoop]
  loop --> path[DeliveryPathClassifier]
  loop --> intent[TurnIntentClassifier]
  loop --> roles[RoleModelRegistry]
  loop --> tools[ToolRegistry]
  tools --> policy[ToolAccessPolicy]
  tools --> writeGate[DeliveryWritePolicy]
  tools --> review[FileReviewService]
  review --> writeGate
  loop --> confirm[DeliveryConfirmPrompt]
  loop --> store[SessionStore]
  loop --> maps[ProjectMapService RepoMapService]
  tools --> explore[ExploreTool SubagentRunner]
  roles --> adapters[ModelAdapter]
```

一轮请求的顺序：

```mermaid
sequenceDiagram
  participant UI as 交互层
  participant AgentLoop as AgentLoop
  participant Path as 路径判定
  participant Gate as 交付门禁
  participant Role as 角色模型
  participant Tool as 工具
  participant Write as 写入管道

  UI->>AgentLoop: 用户输入
  AgentLoop->>Path: 判定日常 询问 进入 继续 或退出
  Path-->>AgentLoop: 本轮路径
  AgentLoop->>Gate: 加载或更新交付状态
  AgentLoop->>Role: 按当前阶段选择模型
  AgentLoop->>Tool: 按模式 评估轮 和交付范围裁剪后执行
  Tool->>Write: 写文件时再检查可写路径
  Write-->>Tool: 允许或拒绝并给出下一步
  AgentLoop->>UI: 待确认时打开确认界面
  UI-->>AgentLoop: 确认正式稿 继续修改 或先停在这里
```

## 4. 模块边界

### 4.1 `delivery` 包

负责：路径判定、阶段状态机、文档目录解析、任务短名、写入范围、评审计数、确认请求和共用确认文案。

不负责：渲染、会话文件格式、模型协议、五种模式切换、命令沙箱。

主要类型：

| 类型 | 职责 |
| --- | --- |
| `DeliveryPath` | `DAILY`、`ASK_PATH`、`ENTER`、`CONTINUE`、`EXIT` |
| `DeliveryPathClassifier` | 根据本轮真实用户输入和当前是否已在交付中判定路径 |
| `DeliveryStage` | `READ`、`MRD`、`PRD`、`PRODUCT_DESIGN`、`TECHNICAL_DESIGN`、`IMPLEMENT`、`ACCEPT`、`CLOSED` |
| `DeliveryDocStatus` | `NONE`、`DRAFT`、`PENDING_CONFIRM`、`OFFICIAL` |
| `DeliverySessionState` | 当前会话的交付快照，不可变 |
| `DeliveryController` | 进入、退出、推进、退回、记录评审、标正式稿。循环和命令共用 |
| `DeliveryDocLocator` | 解析文档目录、任务短名和当前阶段文件路径 |
| `DeliveryWritePolicy` | 判断某次写入或命令是否允许，并给出拒绝文案 |
| `DeliveryConfirmPrompt` | 确认正式稿、继续修改、先停在这里 |
| `DeliveryConfirmNotes` | 三端共用确认说明 |
| `RejectingDeliveryConfirmPrompt` | 缺省失败关闭，视为先停在这里 |

`DeliverySessionState` 至少包含：

- `active`：是否有进行中的交付
- `goalText`：进入交付时的目标原文，供离开阅读阶段时判断是否先做 MRD
- `pendingGoalText`：询问路径记下的用户原文。下一轮只说“进入交付”时，用它作为目标
- `taskShortName`
- `stage`
- `docStatus`
- `currentDocPath`
- `docRoot`
- `skipMrd`
- `combinedPrd`
- `baselinePaths`
- `baselineConfirmed`
- `mustFixCount`、`shouldFixCount`、`reviewRecorded`
- `acceptanceItems`
- `hasFailedAcceptance`
- `lastExited`：未收口退出后保留的上次交付摘要，供再次进入时询问续做
- 本轮路径：`DAILY`、`ASK_PATH`、`ENTER`、`CONTINUE`、`EXIT`。`ASK_PATH` 时 `active` 仍为假，但门禁快照必须带上该路径

### 4.2 `model` 包

新增：

| 类型 | 职责 |
| --- | --- |
| `ModelRole` | `EXPLORE`、`DESIGN`、`IMPLEMENT`、`REVIEW` |
| `RoleModelConfig` | 某一角色的可选模型名、地址、密钥、协议。空字段表示沿用会话配置 |
| `RoleModelSettings` | 四类角色配置。缺省全部为空 |
| `RoleModelRegistry` | 按角色创建或复用 `ModelAdapter`。未配置时返回会话适配器 |

`RuntimeConfig` 增加 `roles` 字段。旧构造器把 `roles` 设为全部未配置。`merge` 时，覆盖层里某个角色只要出现非空模型名或非空地址，就覆盖该角色；未出现的角色保持原值。`writeUserSettings` 必须把已有 `roles` 写回，避免 `/model` 切换会话模型时丢掉角色配置。

角色单独配置了协议但无法识别时，该角色视为不可用，本轮按角色失败处理，不回退成某个默认协议。

### 4.3 `context` 包

新增 `ProjectMapService`。它读取顶层模块、主要入口文件、`AGENTS.md` / `CLAUDE.md` 约定、已有设计文档路径，再结合 `RepoMapService` 的任务裁剪结果，生成项目地图。

项目地图预算 1500 token。超预算时只保留和当前任务相关的部分，文本包含“项目地图已按当前任务裁剪”。`RepoMapService` 的 2000 token 结构摘要保持现状，两者可以同时出现。

### 4.4 现有包的改动边界

| 包 | 改动 |
| --- | --- |
| `core` | `AgentLoop` 在 `prepareTurn` 判定路径；按角色选模型；并行探索；打开交付确认；把交付状态写入提示 |
| `tool` | `ToolContext` 增加交付门禁快照；`withXxx` 复制该字段 |
| `tools` | 注册 `present_delivery_doc`、`record_delivery_review`；`FileReviewService` 在路径权限之后、生成 Diff 之前调用 `DeliveryWritePolicy` |
| `mode` | `ToolAccessPolicy` 增加交付工具可见性。计划、只读和评估轮不把 `present_delivery_doc`、`record_delivery_review` 发给模型 |
| `session` | `SessionEvent` 增加交付字段；追加和加载 `delivery_state`；分叉复制该状态 |
| `config` | 加载和保存 `roles` |
| `command` | 登记 `/deliver`、`/deliver stop`、`/roles` |
| `cli` / `tui` / `web` | 确认 Adapter、阶段展示、角色模型展示。Web 增加交付确认接口 |
| `instructions` | `SystemPromptAssembler` 追加交付说明、项目地图和证据化回答要求 |
| `subagent` | 探索运行器改用探索角色适配器。并行时钩子保持只读，全部结束后再恢复 |
| `mcp` | `McpServeExposure` 不列出交付工具 |

## 5. 路径判定

`DeliveryPathClassifier` 只看本轮真实用户输入，不看助手上一句。判定顺序：

1. 当前已有进行中的交付：
   - 用户明确说退出交付，或 CLI / TUI 使用 `/deliver stop`：`EXIT`
   - 否则：`CONTINUE`
2. 当前没有进行中的交付：
   - CLI / TUI 使用 `/deliver` 并带目标，或三端出现“进入交付”这类明确说法：`ENTER`
   - 用户明确说按日常改代码、修缺陷，或只是改文件、修缺陷、评估：`DAILY`
   - 像需求、写方案、走设计门禁，但没说走哪条路径：`ASK_PATH`
   - 其余：`DAILY`

`ASK_PATH` 的识别标记包括：做一项、做个、某某需求、写方案、走设计、从 MRD、从 PRD。同时出现“帮我改”“修复这个文件”“按日常”时，按 `DAILY`。拿不准是否像需求时，按 `DAILY`，避免拦住日常改文件。已经像需求但没说路径时，必须走 `ASK_PATH`，不能按修改轮放行。

`ASK_PATH` 本轮按评估轮同样的允许名单拦截：拒绝写文件、全部命令、会改外部状态的工具，以及没有只读标记的动态 MCP。该拦截读取 `ToolContext` 里的本轮路径，不要求此时已经 `active`。系统提示要求本轮只询问进入交付还是日常处理。本轮把用户原文写入 `pendingGoalText`。无头遇到 `ASK_PATH` 时失败关闭，说明回到交互界面选择路径。

询问路径的下一轮，只有用户明确选择后才离开询问：“进入交付”或“走交付”视为进入交付；“按日常”或“日常处理”视为日常路径。仍未选择时，继续按 `ASK_PATH` 拦截，不改业务代码。用户只说“进入交付”而没有新目标时，使用 `pendingGoalText` 作为本次目标。

`ENTER` 时若没有目标，也没有 `pendingGoalText`，本轮询问本次交付目标，不进入交付，并按询问路径拦截写入。有目标时把目标原文写入 `goalText`，并清空 `pendingGoalText`。若存在未收口的 `lastExited`，先询问继续上次交付还是开始新任务。无头遇到该询问时失败关闭。用户选择继续后，恢复上次阶段和文档路径；选择新任务后，生成新的任务短名，不覆盖旧目录。上次交付已经收口时，再次进入默认开始新任务，不询问续做。

`EXIT` 后 `active` 为假，阶段回到日常。已写草稿留在原目录，不删除。未收口退出时，`lastExited` 保留任务短名、阶段和文档根目录。收口完成后清空 `lastExited`。

一个会话同一时刻只有一项 `active` 交付。进行中再次要求开始新交付时，拒绝进入，说明先收口或退出当前交付。

```mermaid
flowchart TD
  input[本轮用户输入] --> active{是否已在交付中}
  active -->|是| exitAsk{是否退出交付}
  exitAsk -->|是| exitPath[EXIT 回到日常]
  exitAsk -->|否| continuePath[CONTINUE 按当前阶段]
  active -->|否| enterAsk{是否明确进入交付}
  enterAsk -->|是| resumeAsk{是否有上次未完成交付}
  resumeAsk -->|是| askResume[询问续做或新任务]
  resumeAsk -->|否| enterPath[ENTER]
  enterAsk -->|否| vague{是否像需求但没说路径}
  vague -->|是| askPath[ASK_PATH 本轮只询问]
  vague -->|否| dailyPath[DAILY 保持现状]
```

## 6. 阶段状态机

进入交付后，初始阶段为 `READ`。助手给出项目地图后，若用户没有要求停在阅读，`DeliveryController` 按 `goalText` 和用户后续说明离开阅读阶段：

- 用户要求从市场和问题写起，或现有信息不足以写 PRD：进入 `MRD`
- 用户明确要求把需求和产品设计写成一份：跳过单独 PRD，进入 `PRODUCT_DESIGN`，产品设计必须同时包含 PRD 所需的场景、范围、非目标和验收要点
- 用户要从中间阶段开始：必须指出已有正式稿路径。助手阅读后打开基线确认。用户确认前停在 `READ`，不进入后续阶段
- 其余默认进入 `PRD`

文档阶段顺序：`MRD` → `PRD` → `PRODUCT_DESIGN` → `TECHNICAL_DESIGN`。每个文档阶段：

1. 允许写当前阶段文档，状态为 `DRAFT`
2. 助手调用 `record_delivery_review` 记录必须改、应该改数量
3. 必须改和应该改为 0 后，调用 `present_delivery_doc` 进入 `PENDING_CONFIRM`
4. 用户确认正式稿后，运行时把该文档标成正式稿，再进入下一阶段
5. 用户选继续修改：回到 `DRAFT`
6. 用户选先停在这里：保持 `PENDING_CONFIRM`

产品设计不是正式稿时，拒绝进入 `TECHNICAL_DESIGN`，也拒绝写技术设计文件。技术设计不是正式稿时，拒绝进入 `IMPLEMENT`，也拒绝改业务代码。用户说“先做起来再说”不改变这两道门禁。要立刻改代码，下一步是先退出交付路径。

项目规则可以指定设计目录和阶段显示名称，但不能取消这两道确认。项目规则若写明小改动不需要设计文档，该任务应留在日常路径，不进入交付路径。进入交付路径后，确认门禁始终成立。

合并 PRD 时，确认产品设计即同时确认其中的用户场景、范围、非目标和验收要点。不允许从一句模糊需求直接进入实现。

`IMPLEMENT` 开始时若当前是计划或只读，拒绝改业务代码，提示切换到可写模式。切换后从 `IMPLEMENT` 继续。

实现阶段的系统提示要求：实现完成后，最终回复写明“实现完成，进入验收”。运行时仅在产品设计和技术设计都是正式稿、当前阶段为 `IMPLEMENT`、本轮最终回复包含该句、且最近一次改后验证不是失败时，进入 `ACCEPT`。验证失败，或产品设计不是正式稿时，留在实现阶段。验收记录可写。业务代码仅在至少一条验收场景已标失败、且需要修复时，按实现阶段规则修改。

用户确认验收收口后，阶段变为 `CLOSED`，`active` 变为假，并清空 `lastExited`。存在失败场景时，确认收口被拒绝，交付保持未完成。

用户停止本轮时，已经追加的 `delivery_state` 保留。尚未完成的确认视为先停在这里，文档保持待确认。恢复后从当前阶段继续。

退回上一文档阶段，或实现 / 验收中发现设计不成立而退回时：该阶段文档标回草稿；其后各阶段正式稿同时失效，状态改回草稿。文件保留，不删除。

```mermaid
flowchart TD
  enter[进入交付] --> read[READ]
  read --> start{从哪一阶段开始}
  start -->|需要 MRD| mrd[MRD]
  start -->|默认| prd[PRD]
  start -->|合并 PRD| pd[PRODUCT_DESIGN]
  start -->|中间阶段| baseline{基线是否确认}
  baseline -->|否| read
  baseline -->|是| chosen[进入用户指定阶段]
  mrd --> prd
  prd --> pd
  pd --> td[TECHNICAL_DESIGN]
  td --> impl[IMPLEMENT]
  impl --> accept[ACCEPT]
  accept --> closed[CLOSED]
  pd -->|未确认| blockTd[拒绝写技术设计]
  td -->|未确认| blockCode[拒绝改业务代码]
```

## 7. 文档目录和文件

`DeliveryDocLocator` 按下面顺序解析文档根目录：

1. 项目规则 `AGENTS.md` 或 `CLAUDE.md` 中有单独一行，以“设计目录：”或 `designDir:` 开头，且相对路径落在当前工作区内：使用该目录。无法解析或路径逃出工作区时，忽略该指定，改走后面的规则
2. 否则若工作区存在 `instruction/`：使用 `instruction/<任务短名>/`
3. 再否则：使用 `docs/delivery/<任务短名>/`

不把交付文档写进 `.agentcode/`。任务短名优先用用户给的短名；未给时从目标生成可读短名，只保留字母、数字、中文和连字符。重名时追加 `-2`、`-3`，不覆盖已有目录。

当前阶段文件名固定为：

| 阶段 | 文件 |
| --- | --- |
| MRD | `mrd.md` |
| PRD | `prd.md` |
| 产品设计 | `product-design.md` |
| 技术设计 | `technical-design.md` |
| 验收 | `acceptance.md` |

合并 PRD 时不创建 `prd.md`。从中间阶段开始时，基线文件可以是用户指出的已有路径，不强迫改名。基线确认后，若当前阶段就是该基线文档，可写路径和正式稿标记都落在该基线文件；后续新阶段仍写到本次任务目录。

存在 `instruction/` 时，验收检查交付文档路径以 `instruction/` 为前缀。

运行时把文档标成正式稿时，只改该文件的文档状态为正式稿，不改其他章节。该写入走 `CanonicalPath` 和 `WorkspaceFileAccess`，不得逃出当前工作区。模型自己把草稿写成正式稿时，写入被拒绝，说明正式稿只能由用户确认产生。

系统提示按阶段列出产品设计要求的完成内容：MRD 含问题、目标用户、现状、成功标准、非目标；PRD 含用户场景、范围、非目标、验收要点；产品设计含用户路径、失败后的下一步、完成标准、非目标、验收场景，能用图说明的必须用图；技术设计含边界、接口、时序、失败策略、调用方影响和验收。运行时不解析这些章节是否写全，但提交确认前当前阶段文档必须存在且非空。

## 8. 写入范围

`DeliveryWritePolicy` 在三处生效：`ToolRegistry.execute`、动态 MCP 执行前、`FileReviewService.reviewAndWrite`。只靠提示词不算完成。

判定顺序：

1. 不在交付路径，且本轮不是 `ASK_PATH`：不追加交付拦截，仍走现有模式和评估轮规则
2. `ASK_PATH`：按评估轮拦截
3. 当前模式是计划或只读：写文档和改业务代码都拒绝，沿用现有模式拒绝文案，并补上“切换到可写模式后再写”
4. 评估轮：拒绝改业务代码。用户明确说 review，或要求修订当前阶段文档时，按文档修订处理，不按评估轮拦截
5. `READ` 阶段：只允许阅读和探索。拒绝写文档、改业务代码，以及全部 `run_command` 和 `background_tasks`
6. 文档阶段：只允许写当前阶段文档。拒绝业务代码、其他阶段文档、`.agentcode/`、全部 `run_command` 和 `background_tasks`
7. 实现阶段：技术设计已是正式稿后，业务代码和命令按当前模式原规则执行，并继续走审批、沙箱、Diff 和改后验证
8. 验收阶段：允许写 `acceptance.md`，并允许按当前模式跑验证命令。业务代码仅在已有失败场景时按实现阶段规则写入。跑命令仍遵守当前无头模式的现有命令规则

文档阶段拒绝命令，是为了避免用 shell 改业务代码。阅读命令也不在文档阶段放开，避免和“全部命令拒绝”分成两套难以核对的名单。文档阶段的阅读走只读工具和探索。需要跑命令时，进入实现或验收阶段，或先退出交付路径。

文档阶段和阅读阶段只放行带只读标记的动态 MCP。没有只读标记的动态 MCP 拒绝执行，避免绕过文件审查管道改工作区。

`undo`、`undo_all`、`checkpoint_restore` 在阅读阶段一律拒绝。在文档阶段只允许恢复当前阶段文档。若会改到业务代码，拒绝并说明当前阶段不能改业务代码。

`save_memory`、`delete_memory`、`todo_create`、`todo_update` 在阅读阶段和文档阶段拒绝。它们会改外部状态，且不是当前阶段交付文档。

默认无头改前询问不能写交付文档，也不能改业务代码。`--mode edit` 可以写当前阶段草稿；技术设计已确认后也可以实现。确认正式稿、选择路径、确认基线、确认验收仍须回到交互界面。

钩子在阅读阶段和文档阶段按只读处理：`hookMayWriteWorkspace` 为假。实现阶段和验收阶段恢复现有规则。

拒绝文案必须包含原因和下一步，例如：

- 产品设计还不是正式稿。请先确认或继续改产品设计。
- 技术设计还不是正式稿。请先确认技术设计，或退出交付路径后按日常修改。
- 当前是文档阶段，只能写当前阶段交付文档。
- 当前模式不能写文档。请切换到可写模式后再写。

```mermaid
flowchart TD
  writeReq[写入或命令请求] --> inDeliver{是否在交付或询问路径}
  inDeliver -->|否| oldRules[现有模式和评估轮规则]
  inDeliver -->|是| askPath{是否询问路径}
  askPath -->|是| deny[拒绝并说明下一步]
  askPath -->|否| modeBlock{计划或只读且要写}
  modeBlock -->|是| deny
  modeBlock -->|否| stage{当前阶段}
  stage -->|阅读| deny
  stage -->|文档阶段| docOnly{是否当前阶段文档且不是命令}
  docOnly -->|是| allowDoc[允许按当前模式写文档]
  docOnly -->|否| deny
  stage -->|实现| tdOk{技术设计是否正式稿}
  tdOk -->|否| deny
  tdOk -->|是| oldRules
  stage -->|验收| acceptWrite{验收记录 验证命令 或失败后的修复}
  acceptWrite -->|是| allowDoc
  acceptWrite -->|否| deny
```

## 9. 确认界面

交付确认复用计划确认的接法：工具只校验并返回正文，`AgentLoop` 打开确认界面，不使用 `awaitUser`，这样确认后可以继续本轮。

`present_delivery_doc` 仅在交付路径、当前为文档阶段、当前模式可写、当前文档存在且非空、且最近一次评审的必须改和应该改都为 0 时成功。否则返回缺的是文档、评审记录、未清零项，还是当前模式不能确认。计划或只读下不能打开确认正式稿，因为确认会改文档状态。

确认选项固定为：

1. 确认正式稿
2. 继续修改
3. 先停在这里

无交互、取消、无效输入、未注入提示，一律视为先停在这里。无头使用 `HeadlessDeliveryConfirmPrompt`，记录“回到交互界面确认”，不把草稿当成正式稿。

另有三类确认，选项写在 `DeliveryConfirmNotes`：

| 场景 | 选项 |
| --- | --- |
| 路径询问后的选择 | 进入交付、按日常处理 |
| 再次进入且存在上次交付 | 继续上次交付、开始新任务 |
| 中间阶段基线 | 确认这些文档是本次基线、先停在阅读 |
| 验收收口 | 确认完成、继续处理、先停在这里 |

Web 新增 `/api/delivery-confirms/`，接法与 `/api/plan-confirms/` 相同。TUI 里会等待确认的动作不得在事件循环线程上执行。

路径询问也可以由模型调用 `ask_user`。无论模型是否提问，运行时都按 `ASK_PATH` 拦截写入。用户下一轮明确选择后，再进入对应路径。

## 10. 角色模型

角色选用：

| 时机 | 角色 |
| --- | --- |
| 阅读、项目地图后的探索、`explore` | `EXPLORE` |
| MRD、PRD、产品设计、技术设计 | `DESIGN` |
| 实现，以及验收失败后的修复 | `IMPLEMENT` |
| 文档评审、验收判断 | `REVIEW` |
| 压缩、回合后反思 | 当前会话模型，不占用角色编制 |

`AgentLoop` 保留旧构造器。未注入 `RoleModelRegistry` 时，全部步骤继续使用传入的会话适配器，旧测试可运行。注入后，每步按当前阶段取角色适配器，不再把会话适配器当成唯一模型。`ExploreTool` 绑定探索角色适配器。界面切换会话模型后，未单独配置的角色跟着会话模型走；已单独配置的角色保持自己的配置。切换角色模型不影响已经写出的文档和阶段状态。无头任务同样按角色选用；角色配置缺失时回退，不因此直接失败。

某一角色调用失败时，本轮改用当前会话模型重试一次。仍失败则停止本轮，说明失败角色、失败配置中的模型名，以及下一步：检查该角色配置，或改回只用当前会话模型。不展示密钥。

只配一个模型时，四类角色都解析成当前会话模型。三端状态和 `/status` 显示当前角色和模型名。`/roles` 列出四类角色当前实际使用的模型名，不列出密钥。

本期用 `settings.json` 的 `roles` 配置角色，不做独立配置界面。示例：

```json
{
  "model": "your-session-model",
  "authToken": "your-api-key",
  "roles": {
    "explore": { "model": "your-explore-model" },
    "design": { "model": "your-design-model" },
    "implement": { "model": "your-implement-model" },
    "review": { "model": "your-review-model" }
  }
}
```

某角色需要另一套服务时，允许写 `baseUrl`、`authToken`、`protocol`。密钥仍只来自环境变量或本地配置，不入库。

```mermaid
sequenceDiagram
  participant AgentLoop as AgentLoop
  participant Registry as RoleModelRegistry
  participant Role as 角色适配器
  participant Session as 会话适配器

  AgentLoop->>Registry: 按当前阶段取角色
  Registry-->>AgentLoop: 角色适配器或会话适配器
  AgentLoop->>Role: 调用模型
  Role-->>AgentLoop: 失败
  AgentLoop->>Session: 用会话模型重试一次
  Session-->>AgentLoop: 成功则继续 仍失败则停止并说明角色
```

## 11. 项目地图、并行探索和证据化回答

需要项目地图的时机：

- 进入交付路径
- 用户要求理解大型项目
- 日常任务明显跨多个模块：本轮用户输入同时出现两个及以上已有顶层目录名，或明确说跨模块、大型项目

`SystemPromptAssembler` 在这些时机注入项目地图。裁剪时通过 `onProgressMessage` 让三端看到“项目地图已按当前任务裁剪”。

同一批工具调用若全部是 `explore`，运行时最多同时跑 3 个，其余排队。混合了非探索工具时，保持现有顺序执行，避免写操作和探索交错。每个探索只查一块范围。主会话只收回摘要和路径。探索失败或超时不阻断本轮，结果文本写明未完成范围。并行期间共享钩子保持禁写；全部探索结束后，主循环按本轮模式恢复 `hookMayWriteWorkspace`。

证据化回答由系统提示约束，不在运行时改写模型正文。凡涉及仓库判断、设计判断或验收结论，提示要求包含结论、依据、未知、下一步。依据至少给出路径。没读到的地方写未知。单纯执行一条已明确的日常操作时，先给结果；若结果依赖仓库判断，再补依据。日常评估问题也遵守证据化回答，且仍不改文件。

搜索没有匹配、连续空搜停止，继续沿用已经落地的规则。

## 12. 验收收口

进入 `ACCEPT` 后，运行时读取已确认产品设计中的验收场景。优先解析“验收场景”标题下的编号列表。解析不到任何一条时，不进入验收，说明无法从产品设计读出验收场景，下一步是补全产品设计并重新确认。

助手按场景给出通过、失败或无法自动验证，并写入 `acceptance.md`。能自动验证的场景结合已有测试结果、改后验证和必要的只读核对。没跑成不写成失败。测试失败、验证失败沿用第七期规则。

三端展示验收清单。无头把同样结论写到标准错误；需要用户确认收口时失败关闭。

存在失败场景时，交付状态保持未完成。全部自动场景通过，且无法自动验证的场景已经列出后，等待用户确认收口。用户确认前，不把本次交付标成完成。

## 13. 会话、恢复和分叉

`SessionStore` 新增事件类型 `delivery_state`。每次进入、退出、阶段变化、文档状态变化、评审计数变化、验收结果变化后追加一条完整快照。恢复时取最后一条合法快照。损坏的交付事件不能阻断会话恢复；没有合法快照时按日常路径处理。

`--resume` 恢复阶段、文档路径和确认状态。`/fork` 在复制模式之后追加分叉时的 `delivery_state`。之后两个会话各自追加，互不影响。

`SessionEvent` 用新增字段保存交付快照 JSON，旧构造器把该字段留空。旧会话没有该事件时，行为与现在相同。

## 14. 提示、命令和展示

系统提示在交付路径中追加：当前任务短名、阶段、文档状态、可写范围、当前角色和模型名、不得口头跳过确认。日常路径不追加交付阶段，但在需要时仍可追加项目地图和证据化回答要求。

`AgentLoop.modeConstraint` 继续描述五种模式。交付约束另段追加，不改五种模式原文。

CLI / TUI 新增：

- `/deliver <目标>`：进入交付。没有目标时拒绝进入，说明先给出本次交付目标
- `/deliver stop`：退出交付
- `/roles`：显示四类角色实际模型名

Web 不依赖斜杠命令。用户发送“进入交付”并说明目标，效果相同。只有“进入交付”、没有新目标、也没有 `pendingGoalText` 时，本轮询问目标，不进入交付。有 `pendingGoalText` 时，按第 5 节沿用该目标。`/api/state` 增加当前阶段、文档状态、角色和模型名，不返回密钥。

三端持续显示任务短名、当前阶段、文档状态。验收阶段同时显示清单。

## 15. 失败策略

| 失败 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- |
| 路径询问 | 询问进入交付还是日常处理 | 本轮不改业务代码，等待用户选择 |
| 已有进行中的交付又要新开 | 先收口或退出当前交付 | 不进入新交付 |
| 产品设计未确认就写技术设计 | 拒绝写入，说明先确认产品设计 | 本轮继续，可改产品设计 |
| 技术设计未确认就改业务代码 | 拒绝写入，文件保持原样 | 本轮继续，可改技术设计或退出交付 |
| 文档阶段写业务代码或跑命令 | 拒绝，说明当前只能写当前阶段文档 | 本轮继续 |
| 计划或只读写文档或确认正式稿 | 拒绝，说明切换到可写模式 | 本轮继续阅读 |
| 项目规则试图取消确认门禁 | 仍拒绝跳过确认，说明先确认设计或退出交付 | 本轮继续 |
| 评审未记录或未清零就提交确认 | 拒绝提交，列出未清零项 | 本轮继续修订 |
| 无头待确认、待选路径、待确认收口 | 停止并说明回到交互界面 | 本轮结束 |
| 角色模型失败 | 先看到回退；仍失败则看到失败角色 | 回退成功则继续；否则本轮停止 |
| 探索失败 | 结论写明未完成范围 | 本轮继续 |
| 项目地图裁剪 | 进度里看到裁剪说明 | 本轮继续 |
| 验收场景解析失败 | 不能进入验收，说明补全产品设计 | 停在实现完成后的阅读 |
| 验收有失败场景 | 清单标出失败项 | 不得标成完成 |
| 交付事件损坏 | 按日常路径恢复，不阻断会话 | 可继续日常任务 |
| 对外 MCP 调用交付工具 | 保持现有失败关闭 | 不推进阶段 |

## 16. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| CLI / TUI / Web | 增加交付确认 Adapter、阶段展示、角色展示。Web 增加确认接口和状态字段 |
| 无头 | 默认可阅读。`--mode edit` 可写草稿。确认类步骤失败关闭 |
| `AgentLoop` 旧构造器 | 未注入角色登记表时，全部使用传入的会话适配器，保持旧测试可运行 |
| `DefaultTools` 旧工厂 | 不传入交付工具时，工具表与现在相同 |
| `RuntimeConfig` 旧构造器 | `roles` 为空，四类角色回退会话模型 |
| `SessionStore` 旧会话 | 没有 `delivery_state` 时按日常路径加载 |
| `ToolContext` 旧构造器 | 交付门禁为空，不追加交付拦截 |
| 对外 MCP | 工具列表不变 |
| 现有评估轮、计划确认、改后验证测试 | 不进入交付路径时，断言保持不变 |
| `settings.json` | 可新增 `roles`。旧文件没有该字段时行为不变 |
| `writeUserSettings` | 必须保留已有 `roles`，避免切换会话模型时丢失 |

## 17. 实现顺序

按产品设计：先 P8-01，再 P8-02，再 P8-03，最后 P8-04。确认技术设计后，先改 `design-standards.md`，再改代码。

1. **P8-01**：`ProjectMapService`、提示注入、并行探索上限、探索失败写回、证据化回答提示。日常路径先受益。
2. **P8-02**：`roles` 配置、`RoleModelRegistry`、循环按角色选模型、失败回退、`/roles` 和三端展示。
3. **P8-03**：`delivery` 包、路径判定、阶段状态机、写入范围、确认界面、会话事件、`/deliver`。
4. **P8-04**：验收场景解析、验收记录、收口确认、失败不得完成。

每一步都补对应测试。不进入交付路径时，现有全量测试必须继续通过。

## 18. 测试方案

测试不访问真实模型接口。角色回退用 Mock 适配器制造失败。

| 编号 | 覆盖 |
| --- | --- |
| T1 | “帮我改这个文件”判定为日常路径，不创建交付文档 |
| T2 | “做一项某某需求”判定为询问路径，写入和命令被拒绝 |
| T3 | `/deliver` 或“进入交付”后状态为阅读，并生成项目地图 |
| T4 | 项目地图超预算时出现裁剪说明 |
| T5 | 同一批 4 个探索最多 3 个并行；失败探索的范围出现在结果中 |
| T6 | 只配会话模型时，角色解析全部回到会话模型 |
| T7 | 设计和实现配置不同模型名后，对应阶段取到不同适配器；展示不含密钥 |
| T8 | 角色适配器失败后回退会话模型；再失败则停止并带上角色名 |
| T9 | 产品设计未确认时写业务代码被拒绝，文件内容不变 |
| T10 | 产品设计确认后可写技术设计，仍不能改业务代码 |
| T11 | 技术设计确认后，可写模式可以改业务代码 |
| T12 | 阅读阶段和文档阶段 `run_command` 被拒绝；验收阶段允许跑验证命令 |
| T28 | `ASK_PATH` 时即使交付尚未 `active`，写入仍被拒绝 |
| T29 | 文档阶段没有只读标记的动态 MCP 被拒绝 |
| T30 | `/deliver` 没有目标时拒绝进入 |
| T31 | 询问路径的下一轮未选择时，写入仍被拒绝；选择“按日常”后恢复日常写入 |
| T32 | 实现阶段验证失败时不能进入验收；回复“实现完成，进入验收”且验证未失败时可以进入 |
| T33 | 询问路径后只说“进入交付”时，使用上一轮记下的目标进入交付 |
| T13 | 评审未清零，或文档为空时，`present_delivery_doc` 失败 |
| T14 | 无头确认提示视为先停在这里 |
| T15 | 默认无头写交付文档失败；`--mode edit` 可写草稿，确认仍失败关闭 |
| T16 | 只读或计划模式进入交付后可以阅读，写文档被拒绝 |
| T17 | 恢复和分叉后交付状态仍在，且分叉后互不影响 |
| T18 | 退出交付后日常写文件恢复；再次进入可看到上次交付摘要 |
| T19 | 存在 `instruction/` 时，文档写到 `instruction/<任务短名>/`，路径以 `instruction/` 为前缀 |
| T25 | 项目规则指定其他设计目录时，确认门禁仍然拒绝未确认就改业务代码 |
| T26 | 计划或只读下 `present_delivery_doc` 失败 |
| T27 | 未收口退出后再进入会询问续做；收口后再进入开始新任务 |
| T20 | 验收解析出 3 条场景；1 条失败时不能标成完成 |
| T21 | 没有产品设计正式稿时不能进入验收 |
| T22 | 不进入交付时，评估轮拦截和改后验证保持现状 |
| T23 | 对外 MCP 工具列表不出现交付工具 |
| T24 | 全量测试通过 |

产品验收场景 4、5、11 中依赖真实阅读质量的部分，用固定仓库夹具和 Mock 回复核对提示、路径和清单结构。回答是否写对业务结论，不作为单元测试的唯一判据。

## 19. 规范更新

确认技术设计后、改代码前，更新 `design-standards.md`：

1. 包定位表增加 `delivery`：交付路径、阶段门禁、文档目录和写入范围。不负责五种模式和命令沙箱。
2. 新增约束：交付路径里，产品设计未确认不写技术设计，技术设计未确认不改业务代码。该拦截必须由运行时执行。
3. 新增约束：`ToolContext.withXxx` 必须复制交付门禁字段。
4. 维护记录写明日期和原因。

## 20. 评审记录

- 0.1：按已确认的第八期产品设计起草。补齐路径判定、阶段状态机、写入范围、角色模型、项目地图、并行探索、确认界面、会话事件、失败策略、调用方影响和测试方案。
- 0.2：评审后修订。必须改：写明项目规则不能取消确认门禁；阅读阶段只允许阅读；验收阶段允许跑验证命令。应该改：补上各阶段文档完成内容和空文档不能提交；无头按角色选用；切换角色不影响已写文档；计划或只读不能确认正式稿；`AgentLoop` 旧构造器保持单模型；review 按文档修订；取消本轮保留交付状态；基线文件可写；标正式稿走工作区路径；未收口退出才询问续做。
- 0.3：复评后修订。必须改：询问路径即使尚未进入交付也要写入门禁快照并拦截；阅读和文档阶段拒绝非只读动态 MCP。应该改：写清离开阅读和进入验收的条件；询问未选择时继续拦截；设计目录只认固定写法；计划只读评估轮不暴露交付写工具；阅读阶段拒绝撤销；验收跑命令仍走无头现有规则；`/deliver` 无目标时拒绝；写入流程图与判定顺序对齐。
- 0.4：再评后修订。应该改：保存进入时的目标原文；写清询问后的选择用语；进入交付没有目标时先询问；进入验收改为固定回复加验证结果，避免靠猜测推进；写入判定先排除询问路径。
- 0.5：再评后修订。应该改：询问路径记下待确认目标，下一轮只说“进入交付”时沿用该目标；跨模块日常任务的项目地图触发条件写清。
- 0.6：再评后修订。应该改：Web 和自然语言入口在没有新目标时，先看是否已有待确认目标，避免和第 5 节冲突。必须改和应该改已清零，仍待确认。
- 0.7：修正时序图。参与者不能命名为 `Loop`，Mermaid 会把它当成保留字 `loop`。两张时序图改用 `AgentLoop`。必须改和应该改仍清零，仍待确认。
- 0.7：使用者确认，标为正式稿。开始按实现顺序开发。
