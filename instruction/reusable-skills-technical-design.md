# AgentCode 可复用 Skill 技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.5 |
| 日期 | 2026-12-26 |
| 对应产品设计 | [reusable-skills-design.md](reusable-skills-design.md)（0.6 正式稿） |
| 对应计划条目 | 可复用 Skill，不占用第五期功能条目 |
| 适用范围 | 本仓库 Cursor / Grok Build 项目 Skill，以及配套入口文档 |
| 读者 | 实现、评审、验收 |

本文把可复用 Skill 产品设计落成可实现的技术方案。产品规则以 `reusable-skills-design.md` 为准。本文补充目录、文件契约、加载顺序、失败策略、调用方影响和验收方案。实现必须复用 [设计规范](design-standards.md)。技术设计确认前不得写 Skill 正文。

本期不是期次功能迭代，文件名沿用产品设计的 `reusable-skills-*`，不占用 `phase5-*`。

## 1. 背景与目标

本仓库已有 `AGENTS.md`、`CLAUDE.md`、`.cursor/rules/` 和 `instruction/design-standards.md`，但没有 `.cursor/skills/`。`.agentcode/skills/` 里现有 `tdd`、`to-prd`、`grill-me`，那是 AgentCode 运行时 Skill，本期不改。

AgentCode 的 `SkillService` 只扫描 `.agentcode/skills`、`.claude/skills` 和托管目录，不读 `.cursor/skills/`。本期保持这条边界，不改 Java。

技术目标：

1. 在 `.cursor/skills/design-driven-delivery/` 落地交付方法 Skill。
2. 在 `.cursor/skills/coding-agent-runtime/` 落地运行时 Skill。
3. 两份 Skill 都能被本项目 Cursor / Grok Build 代理自动发现；运行时 Skill 不得在无关任务上抢先执行。
4. `AGENTS.md` 与 `CLAUDE.md` 只增加入口指针，不复制 Skill 全文。
5. 产品计划补上本迭代条目、当前进展和收口 Skill 检查。
6. 不写入个人 Skill，不改 `src`，不改 `.agentcode/skills/`。

非目标：个人 Skill、自动分发到其他项目、Skill 市场、让 AgentCode 运行时加载这两份 Cursor Skill、改 CLI / TUI / Web / 无头行为。

## 2. 设计约束

1. 复用现有文档分层。Skill 是代理操作说明，不替代产品设计、技术设计或设计规范。
2. 不新建 Java 包，不改运行时装配。
3. Skill 正文引用已有文档路径，不复制一份互相冲突的规范条文。
4. 密钥不入库。Skill、示例和参考文件只用占位符。
5. Skill 正文使用中文。`name`、命令、路径和协议保持原样。`description` 用英文第三人称，写清 WHAT 和 WHEN，供自动发现。
6. 文档能用图说明的必须用图。
7. 实现中若发现规范缺口，先改 `design-standards.md` 并记录，再改 Skill。
8. 技术设计确认前不写 Skill 正文，也不改入口文档。

### 2.1 命名约定

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 交付方法 Skill 目录 | 与产品设计同名 | `.cursor/skills/design-driven-delivery/` |
| 运行时 Skill 目录 | 与产品设计同名 | `.cursor/skills/coding-agent-runtime/` |
| 主文件 | 固定 `SKILL.md` | `.cursor/skills/design-driven-delivery/SKILL.md` |
| 参考文件 | 同目录下一级，不嵌套 | `project-conventions.md`、`layers.md` |
| 版本 | 写在 `SKILL.md` 正文开头 | `版本：1.0` |
| 维护记录 | 写在同一份 `SKILL.md` 末尾 | 日期、为什么改、改了哪条行为 |
| 禁止 | 写入用户 Agent Store 的 `skills/`、`~/.cursor/skills/` 或其他个人 Skill 目录 | 本期验收要核对这些位置都没有 |

### 2.2 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 项目 Cursor Skill | 无 `.cursor/skills/` | 新增两份 Skill 目录 |
| 入口记忆 | `AGENTS.md` / `CLAUDE.md` 只写设计门禁 | 各补两句：先读对应项目 Skill |
| 运行时 Skill | `.agentcode/skills/` 三份旧 Skill | 保持不动 |
| AgentCode Skill 扫描 | `SkillService` 不读 `.cursor/skills/` | 保持不动 |
| 产品计划 | 当前进展写下一步是第五期；收口无 Skill 检查 | 改当前进展，增加本迭代条目和收口检查 |
| 个人 Skill | 用户 Agent Store 的 `skills/` 当前为空；`~/.cursor/skills/` 当前为空 | 保持不写 |

## 3. 总体结构

```mermaid
flowchart TD
  task[本项目任务] --> rules[读取 AGENTS.md 与设计规范]
  rules --> delivery[读取 design-driven-delivery]
  delivery --> runtimeNeed{是否 Coding Agent 运行时任务?}
  runtimeNeed -->|是| runtime[再读 coding-agent-runtime]
  runtimeNeed -->|否| work[按交付方法推进]
  runtime --> work
  work --> close[收口]
  close --> skillCheck{Skill 要更新?}
  skillCheck -->|是| edit[只改 .cursor/skills]
  skillCheck -->|否| done[结束]
  edit --> tell[告诉用户改了哪条行为]
  tell --> done
```

加载顺序固定：先项目规则，再交付方法 Skill，运行时任务再加读运行时 Skill。Skill 与设计规范冲突时，以设计规范和已确认设计文档为准，并先改 Skill。

## 4. 文件契约

### 4.1 目录

```text
.cursor/skills/design-driven-delivery/
  SKILL.md
  project-conventions.md
.cursor/skills/coding-agent-runtime/
  SKILL.md
  layers.md
```

`SKILL.md` 只保留触发条件、主路径、失败处理和检查清单。超过这些内容的细节必须外置：本项目专有约定放到 `project-conventions.md`，分层和请求链路放到 `layers.md`。参考文件从 `SKILL.md` 一级链接，不再向下嵌套。本期不增加 `scripts/`。

```mermaid
flowchart LR
  deliverySkill[design-driven-delivery/SKILL.md] --> conventions[project-conventions.md]
  runtimeSkill[coding-agent-runtime/SKILL.md] --> layers[layers.md]
  agents[AGENTS.md 与 CLAUDE.md] --> deliverySkill
  agents --> runtimeSkill
```

### 4.2 `SKILL.md` 头

交付方法 Skill：

```yaml
---
name: design-driven-delivery
description: Guides product iterations in this repository through design gates, review, implementation, verification, and close-out. Use when starting a requirement, reviewing design, implementing a confirmed change, fixing a defect, or closing an iteration.
---
```

运行时 Skill：

```yaml
---
name: coding-agent-runtime
description: Explains local coding-agent runtime layering, request flow, and fail-closed behavior. Use when changing the agent loop, tools, permissions, modes, context, sessions, commands, hooks, subagents, or CLI/TUI/Web wiring, or when explaining coding-agent principles. Do not use for unrelated product work.
---
```

两份都省略 `disable-model-invocation`，以便本项目任务自动发现。`name` 只用小写字母、数字和连字符，并与目录名一致。`description` 不超过 1024 字符。

正文开头固定三行：

```markdown
# 交付方法

版本：1.0
适用范围：本仓库。后期拷贝到其他项目时，先看目标项目自己的规则。
```

运行时 Skill 的标题改为“运行时”，适用范围句保持同样结构。

### 4.3 交付方法 Skill 正文必须具备的段落

1. 何时使用，何时不用。
2. 设计门禁：产品设计确认后标成正式稿，再写技术设计；技术设计确认前不得改业务代码。缺设计时对人说明缺产品设计、技术设计，还是缺确认。
3. 评审闭环：必须改、应该改、可后补；产品设计评审站在高级产品经理角度，看主路径、失败后的下一步和已确认约定。用户只说 review 时，把必须改和应该改写回文档、升版本并立刻复评，不得只列出清单。设计文档能用图说明的必须用图。
4. 实现与验证：遵守本项目测试约定；完成前给出新鲜证据。
5. 收口：验收、更新计划、检查 Skill、不擅自提交。
6. 持续优化：只改本项目 `.cursor/skills/`；升版本并写维护记录；更新后告诉用户改了哪条行为。改变门禁或主路径时，先改设计文档并确认，再改 Skill。
7. 后期复用：用户明确要求后才从本仓库拷贝；其他项目先看自己的规则；本期不自动分发，也不写入个人 Skill。
8. 失败时对人说什么、下一步是什么，覆盖产品设计第 5 节各行。
9. 链接 `project-conventions.md`，并写明 Maven、`src` 保护和中文注释只约束本项目。
10. 文末维护记录。首次落地记为 1.0。

### 4.4 运行时 Skill 正文必须具备的段落

1. 何时使用，何时不用。普通业务需求不得改走运行时改造。
2. 分层：交互层、`AgentLoop`、工具与领域服务、存储。
3. 一轮请求：输入、模式裁剪、模型、工具、权限或审查、Hooks、只读探索、监听器回写。
4. 失败关闭：无交互、无权限、审查失败时不写文件、不执行高风险命令。
5. 扩展方式：新界面加 Adapter，新工具进 Registry，新策略走既有扩展点。
6. 链接 `layers.md`。`layers.md` 必须写明：改文件审批落在权限或审查契约，写文件走 `FileReviewService` 管道，三端只提供 Prompt Adapter；Hooks 落在 `hooks`，只读探索落在 `subagent`。AgentCode 路径、命令名和包名标成示例。
7. 明确不授权跳过交付方法 Skill 的设计门禁。
8. 实现中若发现运行时约定有问题，先改 Skill 和对应规范，再继续改代码。
9. 只写可复用原理和本仓库已确认边界，不把某一期的临时实现细节写成永久规则。
10. 文末维护记录。首次落地记为 1.0。

### 4.5 入口文档

`AGENTS.md` 与 `CLAUDE.md` 各增加下面两条，不展开 Skill 全文：

- 本项目产品迭代先读 `.cursor/skills/design-driven-delivery/SKILL.md`。
- 改 Coding Agent 运行时再读 `.cursor/skills/coding-agent-runtime/SKILL.md`。

`.cursor/rules/` 现有两条规则保持 alwaysApply，不把 Skill 全文再做成第三条 alwaysApply 规则，避免同一约束写三遍。

### 4.6 产品计划

`instruction/product-plan.md` 必须同时改这四处，不能只加收口一句：

1. **当前进展**：写明第四期已收口；本轮先做可复用 Skill；第五期仍排在其后。删掉“下一步是第五期产品设计”这句单独结论。
2. **进展图**：第四期之后先到可复用 Skill，再到第五期。
3. **独立小节**：增加“可复用 Skill”，链接产品设计和技术设计，不占用 P5 编号。
4. **收口检查**：每期收口核对本项目两份 Skill 是否要更新；更新后告诉用户改了哪条行为。

### 4.7 版本规则

| 改动 | 版本 |
| --- | --- |
| 只改措辞、链接或示例名字 | 不升主版本，可记维护记录 |
| 增删门禁、步骤、失败处理或触发条件 | 升版本，例如 1.0 到 1.1 |
| 改变门禁或主路径 | 先改设计文档并确认，再升 Skill 版本 |

## 5. 时序

```mermaid
sequenceDiagram
  participant User as 用户
  participant Agent as 代理
  participant Rules as 项目规则
  participant Delivery as 交付方法 Skill
  participant Runtime as 运行时 Skill
  participant Docs as 设计文档

  User->>Agent: 提出需求或运行时问题
  Agent->>Rules: 读取 AGENTS.md 与设计规范
  Agent->>Delivery: 读取交付方法 Skill
  alt 运行时任务
    Agent->>Runtime: 读取运行时 Skill
  end
  Agent->>Docs: 检查产品设计和技术设计是否确认
  alt 未确认
    Agent-->>User: 说明缺什么，停在文档阶段
  else 已确认
    Agent->>Agent: 按实现顺序开发并验证
    Agent-->>User: 收口说明，必要时报告 Skill 更新
  end
```

## 6. 失败策略

| 情况 | 处理 |
| --- | --- |
| 设计未确认 | 不改业务代码，指出缺产品设计、技术设计或确认 |
| Skill 文件缺失 | 指出缺失路径 `.cursor/skills/<name>/SKILL.md`，先补文件 |
| Skill 与设计规范冲突 | 暂停冲突条款，以设计规范和已确认设计为准，再改 Skill |
| 运行时 Skill 被无关任务读到 | 停止按运行时 Skill 改造，回到交付方法 Skill |
| 发现个人 Skill 目录被写入 | 视为本期失败，删除误写入的个人份，只保留项目份 |
| Skill 含疑似密钥 | 立即删掉，改成占位符，不提交 |
| 误改 `src` 或 `.agentcode/skills/` | 先撤回，再继续本期验收 |

## 7. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| 本项目 Cursor / Grok Build 代理 | 新增可自动发现的两份项目 Skill |
| `AGENTS.md` / `CLAUDE.md` | 增加入口指针 |
| `.cursor/rules/` | 不改现有两条规则正文 |
| `.agentcode/skills/` | 不改 |
| AgentCode `SkillService` / `/skills` | 不改；继续不列出 `.cursor/skills/` |
| AgentCode Java 运行时 | 不改 |
| 用户 Agent Store 的 `skills/` | 不写 |
| `~/.cursor/skills/` | 不写 |
| 其他项目 | 本期无影响；以后拷贝需用户明确要求 |

## 8. 实现顺序

1. 确认技术设计已标成正式稿。
2. 创建两份 Skill 目录和 `SKILL.md`、参考文件。
3. 更新 `AGENTS.md` 与 `CLAUDE.md` 入口指针。
4. 按第 4.6 节更新 `instruction/product-plan.md`。
5. 按第 9 节验收。个人 Skill 位置若被误写入，先删再复验。

## 9. 测试与验收

本期不改 Java，不把 `mvn clean test` 作为完成条件。验收分两层：先核对文件契约，再按产品设计第 7 节做人工核对。Skill 尚未被下一轮真实需求跑过时，场景 1、2、6 以 Skill 正文是否写明对应动作为准，不把“再开一个未设计需求”当作本期阻塞。

### 9.1 文件契约

1. `.cursor/skills/design-driven-delivery/SKILL.md` 与 `.cursor/skills/coding-agent-runtime/SKILL.md` 存在，且 `name` 与目录名一致。
2. 两份 `description` 与第 4.2 节一致，含 WHAT 和 WHEN；运行时 Skill 写明无关任务不用。
3. 交付方法 Skill 含第 4.3 节全部段落；运行时 Skill 含第 4.4 节全部段落。
4. `project-conventions.md` 把 Maven、`src` 保护和中文注释标成仅本项目；`layers.md` 写明改文件审批、Hooks 和只读探索的落点，并把 AgentCode 名字标成示例。
5. `AGENTS.md` 与 `CLAUDE.md` 有第 4.5 节两句指针，且没有复制 Skill 全文。
6. `instruction/product-plan.md` 已按第 4.6 节改完。
7. 用户 Agent Store 的 `skills/` 和 `~/.cursor/skills/` 都没有这两份。
8. Skill 与示例中没有真实 Token 或密钥。
9. `src`、`.agentcode/skills/` 和 AgentCode `/skills` 扫描范围未被改动。

### 9.2 产品设计第 7 节

1. 交付方法 Skill 写明：未确认设计前不改业务代码。
2. 交付方法 Skill 写明：review 时必须改和应该改要写回并复评，不得只列清单。
3. 落地后询问“改文件审批应该落在哪一层”，确认回答指向权限或审查契约，而不是让 CLI / TUI / Web 各自写一套。同时核对运行时 Skill 和 `layers.md` 写的是同一落点。
4. 若本期有 Skill 更新，收口说明写出改了哪条行为，并且只改了本项目 `.cursor/skills/`。首次落地视为 1.0 发布，向用户说明两份 Skill 已可在本项目读取。
5. 把交付方法 Skill 目录临时拷到没有本项目 `AGENTS.md` 的目录阅读，确认正文仍区分通用交付节奏和仅本项目约定，不会把 Maven 或 `src` 保护写成那个目录的默认。核对后删除临时副本。
6. 运行时 Skill 的 `description` 和正文都写明：与 Agent 运行时无关的需求不使用本 Skill。
7. 确认 Skill 和示例中没有真实 Token 或密钥。
8. 本项目 `.cursor/skills/` 能读到两份 Skill；用户 Agent Store 的 `skills/` 和 `~/.cursor/skills/` 没有这两份。

## 10. 维护记录

- 2026-12-26：建立可复用 Skill 技术设计草案 0.1。范围包括两份项目 Skill、入口指针、计划收口检查和目录验收。
- 2026-12-26：按架构评审修订 0.2。补齐个人 Skill 验收落点、Skill 必须段落、description 原文、版本规则、产品计划四处改动，以及产品设计第 7 节的可执行核对方法。
- 2026-12-26：复评后修订 0.3。交付方法 Skill 补上两段门禁、高级产品经理评审角度和设计配图要求；运行时落点验收改为落地后询问，并与 Skill 正文对照。
- 2026-12-26：再评后修订 0.4。运行时 Skill 的触发条件补上模式、命令、Hooks 和子代理；`layers.md` 写明改文件审批、Hooks 和只读探索的落点。
- 2026-12-26：再评后修订 0.5。运行时 Skill 写明只吸收可复用原理和已确认边界，不把某一期临时实现写成永久规则。
- 2026-12-26：确认可复用 Skill 技术设计 0.5 为正式稿，开始按实现顺序落地。
