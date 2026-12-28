# AgentCode 去掉残留 `.codeauto` 防护技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.2 |
| 日期 | 2026-12-27 |
| 对应产品设计 | [drop-codeauto-guard-design.md](drop-codeauto-guard-design.md)（0.3 正式稿） |
| 对应计划条目 | 更名收尾的后续清理，不占用第七期功能条目 |
| 适用范围 | AgentCode Java 运行时：路径规则、搜索、读取、仓库摘要、指令扫描、Web 预览，以及现行说明和测试 |
| 读者 | 实现、评审、测试 |

本文把已确认的产品设计落成可实现的技术方案。产品规则以 `drop-codeauto-guard-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。

本期取代去掉旧名兼容技术设计第 4.6 节“保留防护”里关于搜索排除和直接读取拒绝的约定。运行时仍然不读取旧目录、不改写旧路径。`.gitignore` 继续忽略残留 `.codeauto`。

## 1. 背景与目标

去掉旧名兼容之后，路径规则里还留着目录级防护：

1. `PathRuleService.EXCLUDED_DIRS` 和 `WorkspaceFileAccess.EXCLUDED_DIRS` 仍包含 `.codeauto`。
2. `PathRuleService.shouldSkip` 因此跳过残留旧目录。搜索、列目录、仓库摘要和嵌套 `AGENTS.md` 扫描都走这套规则。
3. `PathRuleService.decide` 直接读取残留 `.codeauto` 时返回“该路径受保护，不能访问。”
4. `isMissingLegacyProjectDir` 只在旧目录已经不存在时，把旧路径从“受保护”改回“文件不存在”。

技术目标：

1. 两份内置排除名单都去掉 `.codeauto`，并继续保留 `.agentcode`。
2. 删除 `isMissingLegacyProjectDir`。旧目录不在时，读取按现有“文件不存在”处理。
3. 搜索、列目录、仓库摘要、指令扫描、Web 预览、直接读取和改文件，都按普通项目路径处理残留 `.codeauto`。
4. 配置、MCP、Hooks 继续只读新名字。
5. `.gitignore` 不改。
6. 测试改为证明残留旧目录按普通目录处理，同时证明旧配置仍不生效、`.agentcode` 仍受保护。

非目标：自动删除用户磁盘上的旧目录；恢复旧路径改写、旧检查点或旧分支管理；把残留旧配置重新接回加载；改 `.gitignore`；改写历史设计文档。

## 2. 设计约束

1. 复用现有分层。路径规则继续留在 `fs.PathRuleService`。读写入口继续留在 `WorkspaceFileAccess`。搜索、列目录、仓库摘要、指令扫描和 Web 预览继续调用现有规则，不各自再写一套旧目录判断。
2. 不新建专用包，也不留“旧目录防护”空壳方法。
3. 两份 `EXCLUDED_DIRS` 必须同时改，避免一份跳过、一份放行。
4. 路径比较继续走 `CanonicalPath`。越界、敏感文件、忽略规则失败关闭保持现状。
5. 注释一律中文。类型名、方法名、命令和对外协议保持原样。
6. 测试通过公共接口验证行为。证明旧配置不生效、残留目录按普通路径处理时，测试输入可以继续写出 `.codeauto`。
7. 实现时先更新 `design-standards.md` 第 6.9 条并记录：内置排除目录不再包含残留 `.codeauto`。先改规范，再改代码。
8. 旧公共构造器和方法尽量保留。`WorkspaceFileAccess.isExcluded` 若已无调用方，仍同步名单，不在本期删除该方法。

### 2.1 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| `PathRuleService.EXCLUDED_DIRS` | 含 `.codeauto` | 去掉 `.codeauto`，保留 `.agentcode` |
| `WorkspaceFileAccess.EXCLUDED_DIRS` | 含 `.codeauto` | 同步去掉 |
| `isMissingLegacyProjectDir` | 旧目录不存在时，读取不当成受保护 | 删除该方法及 `decide` 中的调用 |
| 搜索 / 列目录 / 仓库摘要 / 指令扫描 | `shouldSkip` 跳过残留 `.codeauto` | 按普通目录处理 |
| 直接读取残留旧文件 | 提示路径受保护 | 文件在则读取；文件不在则提示不存在 |
| Web 预览 | `WorkspaceFileService` 走 `resolveReadable`，因此拒绝残留旧文件 | 随读取规则放开 |
| 改文件 | `resolveWritable` 本来就不因排除目录拒绝 | 保持现状，继续走审批和 Diff |
| 配置 / MCP / Hooks | 只读新名字 | 保持 |
| `.gitignore` | 忽略残留旧配置和 Token | 保持 |
| `git_status` / `git_diff` | 敏感文件打码；残留 `settings.json` 是否出现取决于 Git 忽略 | 不把排除名单重新接进 Git 展示 |
| 现行说明 | `CHANGELOG.md` 和设计规范仍写残留目录继续排除和拒绝读取 | 改成按普通目录处理，Git 忽略保持 |

## 3. 总体结构

```mermaid
flowchart TD
  callers[搜索 列目录 摘要 指令扫描 Web预览 读写工具] --> access[WorkspaceFileAccess]
  callers --> rules[PathRuleService]
  rules --> excluded{内置排除目录?}
  excluded -->|.agentcode 等| skipOrDeny[搜索跳过 读取按现有保护或可读例外]
  excluded -->|普通目录 含残留 .codeauto| ordinary[按忽略规则和敏感文件继续判断]
  ordinary --> disk[工作区文件]
  config[ConfigLoader / McpService / HookService] --> newOnly[只读 .agentcode 和 AGENTCODE_*]
  gitignore[.gitignore] --> hide[继续忽略残留旧配置和 Token]
```

读取时序：

```mermaid
sequenceDiagram
  participant UI as 工具或 Web 预览
  participant Access as WorkspaceFileAccess
  participant Rules as PathRuleService
  participant Disk as 工作区文件
  UI->>Access: 读取调用方给出的路径
  Access->>Rules: 按原路径做越界、排除、忽略和敏感检查
  alt 路径落在 .agentcode 且不是可读产物
    Rules-->>UI: 该路径受保护，不能访问
  else 路径落在残留 .codeauto 且文件存在
    Disk-->>UI: 返回文件内容
  else 路径不存在
    Disk-->>UI: 文件不存在
  end
```

搜索时序：

```mermaid
sequenceDiagram
  participant Tool as grep_files / glob_files / list_files
  participant Rules as PathRuleService
  participant Disk as 工作区文件
  Tool->>Rules: shouldSkip
  alt 命中 .agentcode 或其他内置排除目录
    Rules-->>Tool: 跳过
  else 残留 .codeauto 下的普通文件
    Disk-->>Tool: 可以进入结果
  end
```

## 4. 模块设计

### 4.1 路径规则

`PathRuleService`：

- `EXCLUDED_DIRS` 删除 `.codeauto`。
- 删除 `isMissingLegacyProjectDir`。
- `decide` 恢复为：排除目录且不是 `.agentcode` 可读产物时拒绝；不再为旧目录名开例外。
- `shouldSkip` 继续先看 `isExcludedDir`。名单去掉 `.codeauto` 后，残留旧目录不再整树跳过。
- 敏感文件、`.agentcodeignore`、忽略文件解析失败关闭，全部保持现状。

`WorkspaceFileAccess`：

- `EXCLUDED_DIRS` 同步删除 `.codeauto`。
- `resolveReadable`、`resolveWritable` 不新增旧目录分支。
- `resolveWritable` 继续只做越界、忽略文件有效性和敏感文件检查。改残留旧文件仍由 `FileReviewService` 审批。

### 4.2 调用方不各自改规则

下面这些调用方已经走 `PathRuleService.shouldSkip` 或 `WorkspaceFileAccess.resolveReadable`，本期不改它们的控制流：

| 调用方 | 现有接线 | 本期结果 |
| --- | --- | --- |
| `GrepFilesTool`、`GlobFilesTool`、`ListFilesTool` | `shouldSkip` | 残留旧目录下的普通文件可以出现 |
| `RepoMapService` | `shouldSkip` | 残留旧目录里的源文件可以进入摘要 |
| `InstructionLoader` | 扫描嵌套 `AGENTS.md` 时 `shouldSkip` | 残留旧目录里的嵌套 `AGENTS.md` 按普通指令加载 |
| `WorkspaceFileService` | `resolveReadable` | Web 预览可以打开残留旧文件 |
| 读写工具 | `resolveReadable` / `resolveWritable` | 读取放开；改文件仍走审批 |

`ConfigLoader`、`McpService`、`HookService`、`SkillService` 继续只读新路径，不因为搜索放开就改去加载旧目录。

### 4.3 Git 展示和忽略

- `.gitignore` 保持现有 `.codeauto` 规则。
- `GitQueryService` 继续只对敏感文件打码。不把 `.codeauto` 重新加回排除名单，也不为旧目录名单独打码。
- 残留 `.codeauto/settings.json` 不出现在 `git status`，依赖现有 Git 忽略，不依赖路径排除。

### 4.4 文档和规范

- 先改 `design-standards.md` 第 6.9 条：内置排除目录避免扫到 `.agentcode` 和构建产物；直接阅读压缩产物、Bullet 和反思时，仍允许打开 `.agentcode` 下对应目录；`.agentcode` 下的配置、Token、MCP 和评估文件仍拒绝。删除“残留 `.codeauto` 继续排除和拒绝读取”的现行约束，并在维护记录写明替代条款。
- `CHANGELOG.md` 把“残留 `.codeauto` 只继续排除搜索、拒绝直接读取，并保持 Git 忽略”改成：残留 `.codeauto` 按普通目录处理，`.gitignore` 继续忽略其中的本地配置和 Token。
- 去掉旧名兼容正式稿、更名正式稿保留历史原文。
- `instruction/product-plan.md` 收口时更新现状。

## 5. 失败策略

| 失败 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- |
| 读取已不存在的 `.codeauto/...` | 文件不存在 | 本轮继续，工具返回错误 |
| 读取仍在的 `.codeauto/settings.json` | 文件内容 | 继续 |
| 搜索扫到残留 `.codeauto` | 结果里可以出现该目录下的普通文件 | 继续 |
| 残留旧目录里有嵌套 `AGENTS.md` | 该文件进入系统提示 | 继续 |
| 只有旧目录配置，没有新配置 | 尚未配置 Key，并指出新变量和新路径 | 启动可继续，模型调用失败 |
| 只存在 `.codeauto/mcp.json` 或 `hooks.json` | MCP / Hooks 不加载 | 继续 |
| 读取 `.agentcode/settings.json` | 该路径受保护，不能访问 | 本轮继续，工具返回错误 |
| 改残留旧文件但审批拒绝 | 沿用现有审批拒绝说明 | 不写文件 |
| 忽略文件无法解析 | 沿用现有失败关闭 | 阅读、搜索、改文件和 Git 展示失败 |

## 6. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| `GrepFilesTool`、`GlobFilesTool`、`ListFilesTool` | 可以扫到残留 `.codeauto` |
| `RepoMapService` | 残留旧目录里的源文件可以进入摘要 |
| `InstructionLoader` | 残留旧目录里的嵌套 `AGENTS.md` 可以进入提示 |
| `WorkspaceFileService`、Web 预览 | 可以打开残留旧文件 |
| 读写工具 | 可以读取残留旧文件；改文件仍走审批 |
| `ConfigLoader`、`McpService`、`HookService` | 无变化，继续不读旧目录 |
| `GitQueryService` | 无新打码规则；待提交列表仍靠 `.gitignore` |
| 测试 | 防护用例改为普通目录用例；旧配置不生效的用例保留 |
| 使用者 | 若工作区仍留着旧目录，搜索和读取可能看到其中的 Token；需要时自行删除旧目录 |

## 7. 实现顺序

1. 更新 `design-standards.md` 第 6.9 条并记录替代条款。
2. 改 `PathRuleService`：去掉排除名单中的 `.codeauto`，删除 `isMissingLegacyProjectDir`。
3. 改 `WorkspaceFileAccess`：同步去掉排除名单中的 `.codeauto`。
4. 更新 `CHANGELOG.md` 和测试。
5. 跑全量测试。

前一步未完成时，不开始后一步的行为验收。

## 8. 测试方案

新增或调整的测试至少覆盖：

| 编号 | 场景 | 主要落点 |
| --- | --- | --- |
| T1 | 只设置 `CODEAUTO_AUTH_TOKEN` 时，配置中的 Key 为空 | `ConfigLoader` |
| T2 | 只存在 `.codeautoignore` 时，忽略规则不生效 | `PathRuleService` |
| T3 | 搜索和列目录可以返回残留 `.codeauto/settings.json`；仍不返回 `.agentcode/settings.json` | `GrepFilesTool`、`GlobFilesTool`、`ListFilesTool` |
| T4 | 只存在 `.codeauto/mcp.json` 或 `hooks.json` 时，MCP / Hooks 不加载 | `McpService`、`HookService` |
| T5 | 直接读取仍在的 `.codeauto/settings.json` 时，返回文件内容 | `ReadFileTool` |
| T6 | 项目 `.codeauto` 已不在时，读取 `.codeauto/compacted/x.md` 或对应绝对路径，按文件不存在处理 | `ReadFileTool` |
| T7 | 残留 `.codeauto/compacted/x.md` 仍在时，直接读取打开旧文件，不改读 `.agentcode/compacted/x.md` | `ReadFileTool` |
| T8 | 残留 `.codeauto` 下的嵌套 `AGENTS.md` 进入指令加载结果 | `InstructionLoader` |
| T9 | `.agentcode/settings.json` 直接读取仍提示路径受保护 | `ReadFileTool` |
| T10 | 工作区存在 `.codeauto` 时，无头标准错误不再出现旧名字提示 | `HeadlessRunner` |
| T11 | 残留旧目录里的源文件可以进入仓库摘要 | `RepoMapService` |
| T12 | Web 预览可以打开仍在的 `.codeauto/settings.json` | `WorkspaceFileService` 或 Web 文件内容接口 |
| T13 | 残留 `.codeauto/settings.json` 仍不出现在 `git status` 待提交列表 | `git_status`、`.gitignore` |
| T14 | 全量 `mvn clean test` 通过 | 全部测试 |

改残留旧文件不新增审批分支。写工具继续走现有 `FileReviewService`，沿用已有审批测试，不单开一套旧目录审批。

手工验收按产品设计第 6 节执行。技术设计确认前不开始实现，也不做这些验收。

## 9. 评审记录

- 0.1：根据已确认的产品设计 0.3 写出初稿。写明两份排除名单同步修改、删除旧目录缺失例外，以及搜索、摘要、指令扫描和 Web 预览都复用现有规则。
- 0.2：评审补上仓库摘要、Web 预览和 `git status` 仍忽略残留配置的测试；写明改文件不新增审批分支。
- 0.2：使用者确认，标为正式稿。
