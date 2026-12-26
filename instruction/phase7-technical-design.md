# AgentCode 第七期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.6 |
| 日期 | 2026-12-26 |
| 对应产品设计 | [phase7-design.md](phase7-design.md)（0.6 正式稿） |
| 对应计划条目 | P7-01、P7-02、P7-03 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web、无头 |
| 读者 | 实现、评审、测试 |

本文把第七期产品设计落成可实现的技术方案。产品规则以 `phase7-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。

## 1. 背景与目标

第六期已经让评估改变下一轮，经验链可按轮查看，外部 Agent 也能只读接入。当前缺口是：

1. `AgentLoop.handleAssistantStep` 在模型给出最终文本后立刻 `finishTurn`。本轮即使成功改过文件，也不会补跑测试。`TestRunStore` 只记录模型自己发起且被识别为测试的命令。
2. `SessionStrategyState` 只累计连续工具失败和自动压缩。测试命令跑完但退出码非 0 时，`run_command` 返回 `ok()==false`，当前会被记成连续工具失败；验证失败也不会进入下一轮提示。
3. `RepoMapService.snapshot` 只按路径排序，超预算后从前往后截断。缓存键只有文件内容指纹，不能按当前任务重排。

技术目标：

1. 本轮成功改文件后，若最后一次改文件之后还没有已识别测试结果，循环在结束前通过现有 `run_command` 补跑唯一推断出的验证命令。通过、失败、没跑成都通知界面。
2. 验证失败写入会话策略，下一轮提示和三端说明同时出现。没跑成只展示原因，不触发验证失败策略。验证失败不计入连续工具失败。
3. 摘要仍限 2000 token。超预算时按当前任务和本会话改过的文件优先保留，并让三端看见裁剪说明。

非目标：自定义验证配置、用 lint 代替测试、自动提交、Linux 沙箱、Web 多窗口、把 `.cursor/skills/` 接到 AgentCode、对外 MCP 触发验证。

## 2. 设计约束

1. 复用现有分层。命令推断、验证结论和摘要排序放在领域服务。`AgentLoop` 只决定何时验证、是否继续本轮。三端只展示。
2. 验证命令推断放入现有 `tools` 包。验证结论类型放入现有 `tool` 包。策略扩展现有 `evaluation` 包。摘要排序留在现有 `context` 包。不为单个工具新建包。
3. 自动验证必须走现有工具注册表里的 `run_command`，从而复用审批、沙箱、Hooks、测试识别和取消检查。禁止在循环里直接 `ProcessBuilder`。
4. 自动验证超时固定 300 秒。模型自己发起的命令仍用现有默认 20 秒和上限 300 秒。
5. 验证失败策略必须进入 `SystemPromptAssembler` 产出的系统提示。只改界面文案不算完成。
6. 缺省失败关闭。推断不出唯一命令、命令不存在、审批拒绝、超时、模式不允许，都记为没跑成，不记为测试失败。
7. 计划和只读、只读探索子循环、`mcp serve` 不触发改后验证。
8. 旧公共构造器和方法尽量保留。`RepoMapService.snapshot(Path)` 保持第三期行为：无任务文本、无会话改动列表时仍按路径排序截断。新排序走重载。
9. 领域封闭判别值用枚举。验证结论、策略种类先收成枚举，界面再写出中文。
10. 外部进程读取继续受超时约束。验证命令的工作目录必须是当前执行工作区。
11. 密钥和 Token 不进入验证摘要、测试断言原文或仓库。
12. 注释一律中文。
13. 实现顺序：先 P7-01，再 P7-02，最后 P7-03。
14. 生产路径调用模型必须使用带可见工具列表的三参 `ModelAdapter.next`。
15. 生产路径凡写入系统提示的入口都要带上本轮策略，包括验证失败策略。摘要组装要能拿到当前任务文本和本会话改动文件。

### 2.1 命名约定

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 命令推断 | `VerifyCommand*` | `VerifyCommandResolver`、`VerifyCommand` |
| 验证结论 | `Verification*` | `VerificationOutcome`、`VerificationStatus` |
| 本轮验证状态 | `TurnVerificationState` | 记录是否改过文件、是否已有改后测试 |
| 策略种类 | `StrategyKind` | 新增 `VERIFY_FAILED`、`VERIFY_RECOVERED` |
| 摘要排序 | `RepoMapRank*` | `RepoMapRankHint` |
| 会话改动 | `SessionEdit*` | `SessionEditTracker` |
| 禁止 | 界面自己推断验证命令或累计验证失败 | 推断只走 `VerifyCommandResolver`，计数只走 `SessionStrategyState` |

### 2.2 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 本轮结束 | 最终文本后立刻 `finishTurn` | 结束前检查是否需要验证；失败且仍有步数时把摘要回给模型并继续 |
| 测试记录 | 只记录模型发起的测试命令；超时目前也会被记成测试失败 | 自动验证同样走现有工具路径，写入 `TestRunStore`；超时不记账；沿用已有结果时不重复记账 |
| 命令超时 | 默认 20 秒 | 自动验证传入 300 秒；超时记为没跑成 |
| 策略 | 只有工具失败和压缩 | 增加验证失败与恢复；验证失败不调用会把测试失败算成工具失败的逻辑 |
| 摘要 | 路径排序后截断；缓存只看内容指纹 | 增加带排序提示的重载；缓存键包含任务文本和改动文件 |
| 三端提示 | 已展示第六期策略 | 追加验证进度、结论、没跑成原因和摘要裁剪说明 |
| 无头 | JSON 已有 `tests` | 自动验证写入 `tests`；没跑成写标准错误，不新增退出码规则 |

## 3. 总体结构

```mermaid
flowchart TD
  ui[CLI TUI Web 无头] --> loop[AgentLoop]
  loop --> writeTools[写文件工具成功]
  writeTools --> turnState[TurnVerificationState]
  loop --> modelDone[模型准备结束本轮]
  modelDone --> maybe[maybeVerify]
  maybe --> need{需要验证或沿用失败结论?}
  need -->|否| finishTurn[finishTurn 按最终结论更新策略]
  need -->|是| resolver[VerifyCommandResolver 或沿用已有测试]
  resolver --> runCmd[现有工具路径 run_command]
  runCmd --> tests[TestRunStore]
  tests --> outcome[VerificationOutcome]
  outcome --> listener[AgentLoopListener]
  outcome --> cont{失败且仍有步数?}
  cont -->|是| modelDone
  cont -->|否| finishTurn
  finishTurn --> strategy[SessionStrategyState]
  strategy --> prompt[SystemPromptAssembler]
  loop --> edits[SessionEditTracker]
  edits --> rank[RepoMapRankHint]
  rank --> repoMap[RepoMapService]
  repoMap --> prompt
```

验证命令推断只看当前执行工作区根目录。策略按会话保存。摘要排序读取本轮用户任务和本会话改动文件。`mcp serve` 不进入这条链路。

## 4. P7-01 改后验证

### 4.1 本轮状态

`TurnVerificationState` 由 `AgentLoop` 在 `prepareTurn` 时新建，不落盘。

记录：

- `edited`：本轮是否出现成功的 `write_file`、`edit_file`、`patch_file`、`modify_file`
- `needsVerify`：最后一次成功改文件之后，是否还没有可用的测试结果
- `lastOutcome`：本轮最近一次验证结论
- `continuedAfterCurrentFail`：当前这次失败结论是否已经回传并继续过本轮

规则：

1. 成功改文件后：`edited=true`，`needsVerify=true`，`continuedAfterCurrentFail=false`，同时把相对路径记入 `SessionEditTracker`。
2. 本轮出现已识别测试结果，且发生在最后一次成功改文件之后：`needsVerify=false`，用该 `TestRunResult` 生成结论。沿用模型已跑测试时，不再次执行命令，也不再向 `TestRunStore` 追加同一条。模型测试失败当时不额外打断本轮；等模型准备结束且结论仍是失败时，再按自动验证失败同样处理。模型测试若因超时结束，不得当成已识别测试结果，`needsVerify` 保持 true。
3. `undo`、`undo_all`、`checkpoint_restore` 成功后：若本轮此后没有再次成功改文件，则 `needsVerify=false`，并作废本轮失败结论。不再因旧失败继续本轮，结束时也不因这次已撤销的失败激活验证失败策略。上一轮已经激活的验证失败策略保持不变，因为撤销不等于验证通过。已经展示过的验证结论可保留在界面上，直到被新的改文件覆盖。
4. 计划和只读模式即使误走到写工具，也不把 `needsVerify` 设为 true。模式裁剪仍先拒绝这些工具。
5. 子循环和 `mcp serve` 不注入该状态。未注入时 `maybeVerify` 直接跳过，保持第六期结束行为。

### 4.2 何时拦截结束

下列位置在调用 `finishTurn` 之前，都要先走 `maybeVerify`：

- `handleAssistantStep` 准备接受最终文本
- 空响应耗尽重试后准备结束
- 模型返回 null 后准备结束
- 空工具调用且不是进度，准备结束
- 步数上限准备结束
- `ask_user` 或计划确认导致本轮结束
- 其他原本会结束本轮、且不是取消的路径

取消路径不验证。`stopIfCancelled` 仍直接结束。

`maybeVerify`：

1. 若 `needsVerify==false`：若 `lastOutcome` 是失败，且 `continuedAfterCurrentFail==false`，按下面第 8 到 10 步处理；否则返回“可以结束”。若已有 `lastOutcome`，结束前再通知一次界面，避免结论只出现在中途。
2. 若当前模式是计划或只读，返回“可以结束”，不验证。
3. 调用 `VerifyCommandResolver.resolve(executionCwd)`。
4. 不能唯一确定命令时，生成 `SKIPPED` 结论，`needsVerify=false`，通知界面，返回“可以结束”。
5. 复用 `AgentLoop` 现有工具执行路径跑 `run_command`，输入包含命令和 `timeout=300`。使用独立 `toolCallId`，仍带上 `withTurnId`、`withTestRunStore`、`withHookService`。执行前仍走 `PreToolUse`，执行后走 `PostToolUse`。不得只调 `ToolRegistry` 而跳过 Hooks。
6. 取消发生在验证中：仍按协作式取消处理，不强制打断正在运行的验证进程。当前命令返回或循环再次检查到取消标记后结束本轮，不把未完成验证写成通过。
7. 根据命令结果生成结论，`needsVerify=false`，通知界面。本轮中途不改 `SessionStrategyState`。自动验证不得把测试失败记成连续工具失败。
8. 若结论是失败，且按普通助手步扣减后仍有剩余步数，并且当前不是 `ask_user` 暂停或计划确认停止：把失败摘要作为一条用户消息追加到对话，内容包含摘要和下一步，置 `continuedAfterCurrentFail=true`，返回“继续本轮”。不改写已经写出的助手最终文本。扣减的是刚才那次最终文本助手步，不是验证命令。
9. 若结论是失败，但剩余步数为 0，或当前是 `ask_user` 暂停 / 计划确认停止：结束本轮。若对话里还没有这份失败摘要，结束前补写进去。
10. 若结论是通过或没跑成：结束本轮。没跑成不把摘要回给模型继续空转。

`ask_user` 暂停本轮、或计划确认选择停止时，结束前仍验证。若验证失败，只展示结论，不把摘要回给模型继续，因为本轮在等用户回答，或用户已经选择先停在这里。失败策略留给本轮真正结束后的下一轮。

`finishTurn` 在真正结束本轮时，按本轮最终 `lastOutcome` 更新策略：最终失败则激活验证失败策略；最终通过且此前处于失败策略，则记下恢复提示；最终没跑成则保持原策略。取消本轮时不按验证结论更新策略。这样同一轮先失败后修好，空闲时不会留下失败策略。

同一轮里失败后继续时，只有再次成功改文件，才把 `needsVerify` 重新设为 true。模型若不再改文件而再次给出最终文本，直接结束，不对未再改动的文件重跑验证。失败后继续前，按普通助手步同样减少剩余步数；减完为 0 则不再继续。步数上限路径上剩余步数已是 0，验证失败后直接结束。

自动验证不占用模型步数。它发生在两次模型调用之间。

自动验证通过注册表执行时，仍通知 `onToolStart` 和 `onToolResult`，让用户看见实际命令输出。验证结论另外走 `onVerifyResult`。不把这次内部调用伪装成模型发起的 tool call 消息写入对话；失败后若继续本轮，只追加失败摘要用户消息。

### 4.3 命令推断

`VerifyCommandResolver.resolve(Path executionCwd)` 返回：

- `VerifyCommand`：命令字符串、用于展示的原文
- 或 `AMBIGUOUS` / `NONE`

只检查执行工作区根目录，不向上查找父仓库。路径比较走 `CanonicalPath`。

命中规则与产品设计推断表一致：

| 根目录特征 | 命令 |
| --- | --- |
| `pom.xml` | 有 `mvnw` / `mvnw.cmd` 时用包装脚本 `test`，否则 `mvn test` |
| `build.gradle` 或 `build.gradle.kts` | 有 `gradlew` / `gradlew.bat` 时用包装脚本 `test`，否则 `gradle test` |
| `package.json` 且能解析出非空 `scripts.test` | 有 `pnpm-lock.yaml` 用 `pnpm test`；否则有 `yarn.lock` 用 `yarn test`；否则 `npm test` |
| `go.mod` | `go test ./...` |
| `Cargo.toml` | `cargo test` |
| `pytest.ini`，或 `pyproject.toml` 含 `[tool.pytest` | `pytest` |

Windows 上包装脚本使用 `mvnw.cmd test`、`gradlew.bat test`。其他系统使用 `./mvnw test`、`./gradlew test`。

`package.json` 无法解析，或没有 `scripts.test`，不算命中 Node 一类。同时命中两类及以上，返回 `AMBIGUOUS`。一类都没有，返回 `NONE`。

推断结果必须能被现有 `TestCommandDetector` 识别为测试命令。`go test ./...` 的第一个参数含 `test`，现有检测可通过。

现有检测器只认 `mvnw`、`gradlew`，不认 `mvnw.cmd`、`gradlew.bat`。本期扩展检测器：比较可执行文件名时去掉 `.cmd`、`.bat`、`.exe` 后缀。这样 Windows 包装脚本跑完后仍会写入 `TestRunStore`。`echo mvn test` 仍不算测试。

### 4.4 执行与结论

自动验证复用当前 `ToolContext` 的权限、审查以外的命令路径、沙箱和 `TestRunStore`。不走文件审查。

`VerificationStatus`：

| 状态 | 何时 | 是否写入 `tests` |
| --- | --- | --- |
| `PASSED` | 测试命令跑完且退出码 0 | 是。若本轮已有同一条模型测试结果，不重复追加 |
| `FAILED` | 测试命令跑完且退出码非 0 | 是 |
| `SKIPPED` | 无法推断、命令不唯一、命令不存在、审批或 Hooks 拒绝、模式不允许、超时、沙箱启动失败 | 否 |

命令不存在、超时、拒绝，即使命令文本能被识别为测试，也不记为 `FAILED`。现有 `RunCommandTool` 超时走 `ForegroundOutcome.completed`，会被 `recordIfTest` 记成测试失败。本期必须在记账前排除超时：超时一律不写入 `TestRunStore`，自动验证超时生成 `SKIPPED`。启动失败保持不记账。循环根据工具错误文本区分没跑成原因，生成 `SKIPPED`。

失败摘要复用第四期 `TestRunStore.summarize`，默认不超过 40 行。`VerificationOutcome` 至少包含：状态、命令、摘要、原因、下一步。三端展示同一份 `display()`。

监听器新增默认空实现，避免旧测试被迫改签名：

- `onVerifyStart(String command)`
- `onVerifyResult(VerificationOutcome outcome)`

已有 `onTestResult` 继续在测试记账后触发。自动验证若写入了新的测试记录，仍走 `onTestResult`，同时走 `onVerifyResult`。界面以 `onVerifyResult` 作为本轮验证结论，避免和中途测试结果互相覆盖时说不清。

### 4.5 三端与无头

- CLI：验证开始打印命令；结束后追加结论。没跑成打印原因和下一步。
- TUI：进度区展示同样内容。
- Web：追踪增加验证开始和验证结论事件；对话区展示结论。刷新后仍能从本轮追踪看到最近一次结论。
- 无头：进度和结论写标准错误。JSON 的 `tests` 只包含真正跑完的测试。没跑成不写入 `tests`，但标准错误要有原因。测试失败退出码仍为 0。
- `--resume` 不在单次 `-p` 展示下一轮策略；验证结论仍要写出。

## 5. P7-02 验证失败后的下一步

### 5.1 策略规则

在 `SessionStrategyState` 增加：

- `verifyFailedActive`
- `pendingVerifyRecoveryNotice`
- `lastVerifySummary`

规则：

1. 本轮结束时，若最终验证结论是 `FAILED`，则 `verifyFailedActive=true`，保存失败摘要。
2. 本轮结束时，若最终验证结论是 `PASSED`，则清除 `verifyFailedActive`。若此前为 true，则置 `pendingVerifyRecoveryNotice=true`。
3. `SKIPPED` 不改变 `verifyFailedActive`。上一轮失败策略若仍在，继续保持。
4. 已识别测试命令跑完且退出码非 0 时，不调用 `recordToolResult(false)`。模型自己跑的测试失败同样不计入连续工具失败。测试通过仍按成功清零。超时、拒绝仍按现有工具失败规则。自动验证的测试失败同样不计入。
5. `beginTurn` 冻结的 `StrategySnapshot` 增加 `verifyFailed`。`isEmpty()`、`nextTurnSnapshot()`、`noticeForIdle()`、`noticeForTurnStart()`、`noticeForUpcomingTurn()` 都必须带上验证失败，否则空闲预览和系统提示会漏掉。旧的两参构造保持可用，缺省 `verifyFailed=false`。本轮内新的验证结果只影响空闲展示和下一轮。
6. 恢复说明只在下一轮开始时消费一次。界面预览继续用 `noticeForUpcomingTurn()`，不得自行 `beginTurn()`。
7. 新会话清零。`--resume` 保留。`/fork` 不复制。
8. 取消本轮不把验证失败策略改成通过，也不因未完成验证新激活失败策略。

`StrategyKind` 新增 `VERIFY_FAILED`、`VERIFY_RECOVERED`。`StrategySnapshot.promptRequirement()` 在 `verifyFailed` 为 true 时追加：

`上一轮改后验证失败。先阅读失败摘要，再改相关文件。不要跳过现有模式和审批。`

同一段提示必须带上 `lastVerifySummary`。只写“先阅读失败摘要”而不给出摘要，模型无法执行该要求。

用户看见的文案由 `StrategyNotice` 统一生成：

- 失败：`改后验证失败。下一轮将先看失败摘要，再改相关文件。也可以恢复本轮开始前的检查点。`
- 恢复：`验证失败策略已恢复。可按原来方式继续。`

与第六期策略同时成立时，各条原因都展示，各条要求都进入提示。

### 5.2 落盘

继续写 `<sessionId>.strategy.json`。新增字段缺省为 false 或空，旧文件读入后视为没有验证失败策略。写入失败只警告，本轮继续。

Web 会话状态继续返回 `strategyIdleNotice` 和 `strategyTurnNotice`。刷新后能看到验证失败原因。

### 5.3 提示写入点

所有生产提示入口继续走带策略快照的组装：

- `AgentLoop.refreshSystemPrompt`
- `CliSession.promptFor`
- TUI 初始提示
- Web `systemPrompt(Conversation)`

`CliSession`、TUI、Web 在空闲和本轮开始时继续用现有策略展示点，只是文案可能多出验证失败或恢复说明。无头仅在 `--resume` 后的下一轮把原因写到标准错误。

## 6. P7-03 仓库摘要按任务裁剪

### 6.1 排序提示

新增 `RepoMapRankHint(taskText, editedRelativePaths)`。

- `taskText`：本轮第一条真实用户任务原文。初始提示还没有本轮任务时为空。空响应重试、进度继续提示和验证失败回传都不算任务文本。
- `editedRelativePaths`：`SessionEditTracker` 中本会话成功改过的相对路径。

`RepoMapService` 新增：

`snapshot(Path executionCwd, RepoMapRankHint hint)`

旧 `snapshot(Path)` 等价于空 hint，保持按路径排序。

### 6.2 排序与截断

1. 扫描、忽略规则、敏感文件规则、2000 token 预算不变。
2. 完整摘要未超预算时，输出与现在一致，`truncated=false`，不标记任务裁剪。
3. 超预算时，先输出优先文件：任务文本中出现的相对路径或文件名；任务文本中出现的类型名或符号所在文件；本会话改过的文件。同一文件只出现一次。
4. 其余文件仍按原路径顺序补齐，直到预算用尽。
5. 发生任务相关重排或因此截断时，`truncated=true`，`taskTrimmed=true`。末尾保留 `[repo map truncated]`，并追加 `已按当前任务裁剪`。
6. 若优先文件本身已超预算，仍截断，并同样标记。

`RepoMapSnapshot` 增加 `taskTrimmed`。旧三字段构造保持可用，缺省 `taskTrimmed=false`。

### 6.3 缓存

现有缓存键是内容指纹。本期缓存键改为：内容指纹 + 任务文本 + 改动文件列表。hint 变化必须重算，不能返回上一轮排序。文件变更后的 `invalidate` 保持现状。

### 6.4 组装与展示

`SystemPromptAssembler.assemble` 和 `assembleTurn` 组装摘要时都传入当前 hint。旧的不带 hint 重载保持第三期行为。`AgentLoop.refreshSystemPrompt` 构造 hint 时，任务文本取本轮第一条真实用户任务，不取空响应重试、进度继续提示或验证失败回传。改动文件取 `SessionEditTracker`。CLI / TUI / Web 初始提示没有本轮任务时，只带会话改动文件。

`SessionEditTracker` 与策略一样按会话装配。`CliSession.promptFor`、TUI 初始提示、Web `systemPrompt(Conversation)` 和无头恢复会话时，都从当前会话的 tracker 取改动文件。`--resume` 读回。新会话和 `/fork` 从空列表开始。落盘失败不阻断本轮，本轮仍可用内存列表排序。文件放在会话目录，例如 `<sessionId>.edits.json`。

`AgentLoop` 在本轮第一次发现 `taskTrimmed==true` 时，调用 `listener.onProgressMessage("仓库摘要已按当前任务裁剪")`。同一轮只提示一次。无头写到标准错误。

## 7. 时序

```mermaid
sequenceDiagram
  participant UI as 交互层
  participant Loop as AgentLoop
  participant Model as 模型
  participant Tools as 工具注册表
  participant Resolver as VerifyCommandResolver
  participant Strategy as SessionStrategyState
  participant Map as RepoMapService

  UI->>Loop: 用户任务
  Loop->>Strategy: beginTurn 冻结含验证失败的快照
  Loop->>Map: 按任务和会话改动生成摘要
  Loop->>Model: 带策略和摘要的提示
  Model-->>Loop: 改文件工具
  Loop->>Tools: 写文件
  Tools-->>Loop: 成功
  Loop->>Loop: 标记 needsVerify
  Model-->>Loop: 最终文本
  Loop->>Resolver: 推断验证命令
  Resolver-->>Loop: 唯一命令或无法推断
  Loop->>Tools: 现有工具路径执行 run_command timeout 300
  Tools-->>Loop: 通过 失败或没跑成
  Loop->>UI: 验证结论
  alt 失败且扣减后仍有步数
    Loop->>Model: 回传失败摘要并继续
  else 结束本轮
    Loop->>Strategy: finishTurn 按最终结论更新验证失败或恢复
    Loop->>UI: 空闲提示
  end
```

## 8. 失败策略

| 情况 | 处理 |
| --- | --- |
| 无法推断或命令不唯一 | `SKIPPED`，本轮结束，不触发验证失败策略 |
| 命令不存在或启动失败 | `SKIPPED`，文件保持已改 |
| 审批、网络、外部路径或 Hooks 拒绝 | `SKIPPED`，不重试，不改模式 |
| 验证超时 | `SKIPPED`，不写入 `TestRunStore`，不记测试失败，不进入同轮重验 |
| 测试失败 | `FAILED`，可同轮继续；不计入连续工具失败；本轮以失败结束则写入策略，并把摘要留在对话和下一轮提示里 |
| `ask_user` 或计划确认停止时验证失败 | 展示失败结论，不继续本轮。失败策略留给下一轮 |
| 验证中取消 | 协作式取消，不强制打断验证进程。本轮取消，不写通过，不把策略改成通过，也不因未完成验证新激活失败策略 |
| 策略或改动列表落盘失败 | 警告，内存状态继续 |
| 摘要生成失败 | 本轮不注入摘要，不提示裁剪 |
| 无头默认模式不能改文件 | 不触发验证 |
| 说明中出现密钥 | 按现有隐藏规则处理 |

## 9. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| `AgentLoop` | 记录本轮改文件；结束前验证；失败时可能继续本轮；刷新提示时传入排序 hint；注入策略时带验证失败 |
| `RunCommandTool` | 不改默认超时。自动验证通过输入传入 300 秒。超时不再写入 `TestRunStore` |
| `TestRunStore` / `TestCommandDetector` | 继续记账。检测器去掉 Windows 脚本后缀后再识别。循环负责不重复追加沿用结果 |
| `VerifyCommandResolver` | 新建。只推断，不执行 |
| `SessionStrategyState` / `StrategySnapshot` / `StrategyNotice` | 增加验证失败与恢复。旧两参构造和旧字段保持可读。空闲预览和下一轮快照都要带验证失败 |
| `AgentLoop.recordToolResult` | 已识别测试命令失败不再累加连续工具失败 |
| `SystemPromptAssembler` | `assemble` 和 `assembleTurn` 都能传入 hint；策略快照可能含验证失败要求和失败摘要 |
| `RepoMapService` / `RepoMapSnapshot` | 增加带 hint 的重载和 `taskTrimmed`。旧方法保持按路径截断 |
| `SessionEditTracker` | 新建。按会话装配，记录本会话成功改过的相对路径。CLI / TUI / Web / 无头恢复时加载 |
| `AgentLoopListener` 与三端监听器 | 增加验证开始和结论回调；展示裁剪进度 |
| CLI / TUI / Web 空闲与本轮提示 | 继续读策略说明，文案可能含验证失败 |
| `HeadlessRunner` | 注入验证所需存储和策略；结论写标准错误；JSON `tests` 保持数组语义 |
| `mcp serve` / 子循环 | 不注入验证状态，不跑改后验证 |
| 测试 | 补命令推断、结束前验证、失败继续、策略提示、摘要优先保留 |

## 10. 实现顺序

1. 确认技术设计已标成正式稿。
2. 先更新 `instruction/design-standards.md`：`evaluation` 包职责扩到验证失败策略，并记下维护记录。
3. P7-01：命令推断、本轮验证状态、结束前走现有工具路径、超时不记账、三端和无头展示。
4. P7-01 测试和产品设计第 7 节第 1 到 4 条，以及无头补验。
5. P7-02：策略字段、提示注入、空闲和本轮说明、恢复说明。
6. P7-02 测试和产品设计第 7 节第 5 到 8 条。
7. P7-03：排序 hint、缓存键、裁剪标记、三端进度、会话改动落盘。
8. P7-03 测试和产品设计第 7 节第 9 到 10 条。
9. 全量 `mvn clean test`。更新产品计划。检查两份项目 Skill 是否要吸收“改后验证走现有命令管道、验证失败进入提示、摘要按任务裁剪”。

## 11. 测试与验收

测试通过公共接口验证行为：

1. 只有 `pom.xml` 的目录推断为 Maven 测试命令；同时有带 `scripts.test` 的 `package.json` 时返回不唯一。
2. 模拟循环在成功改文件且模型不再调用工具后，会执行推断命令；最后一次改文件之后模型已跑测试时，不再执行第二次。
3. 计划模式和只读模式不执行验证命令。
4. 验证失败后，若仍有步数，对话中出现失败摘要，且不会在未再改文件时重跑；再次改文件后会再验证。模型自己跑出的测试失败后，若模型直接给出最终文本，同样回传摘要并继续。
5. 验证失败后，空闲说明和下一轮提示都出现先看摘要的要求和失败摘要；随后一轮验证通过后，再下一轮出现已恢复。
6. 验证失败不把连续工具失败次数加一。模型自己跑出的测试失败同样不加一。
7. 命令不存在或超时时，结论是没跑成，不是测试失败；超时不写入 `tests`。
8. 超预算摘要在任务点名靠后类型时包含该类型；小仓库不出现任务裁剪标记；敏感文件不进入摘要。
9. 无头 `--mode edit` 改文件后，标准错误有验证结论；JSON `tests` 含结果；测试失败退出码为 0。

验收按产品设计第 7 节执行。实现完成后跑全量测试。

## 12. 维护记录

- 2026-12-26：建立第七期技术设计草案 0.1。覆盖改后验证、验证失败策略和摘要按任务裁剪。
- 2026-12-26：按架构评审修订 0.2。补上 `ask_user` 结束前也要验证、子循环缺省不验证、自动验证仍通知工具事件、Windows 脚本后缀识别、协作式取消不打断验证进程，以及摘要排序只取本轮真实用户任务。
- 2026-12-26：按架构复评修订 0.3。纠正超时会被记成测试失败的现状；测试失败不计入连续工具失败；模型自跑测试失败后按同样规则继续本轮；失败摘要进入对话和下一轮提示；策略快照和空闲预览带上验证失败；自动验证复用现有工具路径；初始提示组装也能传入排序 hint。
- 2026-12-26：再评后修订 0.4。纠正测试失败当前会返回 `ok()==false` 的现状；补上模型返回 null 也要验证、撤销后作废失败结论、取消不更新策略、失败继续标记，以及会话改动列表按会话装配。
- 2026-12-26：再评后修订 0.5。`ask_user` 和计划确认停止时验证失败不继续本轮；撤销不作废上一轮已激活的验证失败策略。
- 2026-12-26：再评后修订 0.6。补上 `ask_user` 或计划确认停止且仍有剩余步数时，验证失败也结束本轮并补写摘要，避免第 8 到 10 步没有落点。
- 2026-12-26：确认第七期技术设计 0.6 为正式稿，开始按实现顺序开发。
