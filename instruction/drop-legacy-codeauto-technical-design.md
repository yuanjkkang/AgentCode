# AgentCode 去掉旧名兼容技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.2 |
| 日期 | 2026-12-27 |
| 对应产品设计 | [drop-legacy-codeauto-design.md](drop-legacy-codeauto-design.md)（0.3 正式稿） |
| 对应计划条目 | 更名收尾，不占用第七期功能条目 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web、无头，以及现行说明和测试 |
| 读者 | 实现、评审、测试 |

本文把已确认的产品设计落成可实现的技术方案。产品规则以 `drop-legacy-codeauto-design.md` 为准。本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md)。

本期取代更名技术设计里这些兼容约定：旧名字检测、旧路径映射、检查点合并旧引用、`codeauto/` 分支仍视为本产品管理。更名技术设计里“运行时不再读取旧目录”的结论继续有效。

## 1. 背景与目标

运行时已经只读写 `.agentcode`、`.agentcodeignore` 和 `AGENTCODE_*`。还留在代码里的兼容点是：

1. `LegacyNameNotice` 在 CLI、TUI、Web、无头启动时检测旧目录和 `CODEAUTO_*`，并展示一次提示。
2. `LegacyProjectPath` 由 `WorkspaceFileAccess` 在读写前调用，把 `.codeauto/...` 改写到 `.agentcode/...`。
3. `GitCheckpointService` 列出时合并 `refs/codeauto/checkpoints`，新建时若新引用不存在就接上旧引用尖端。
4. `GitWorktreeService` 删除和回滚时仍把 `codeauto/` 当成可管理分支。
5. Web `deleteSession` 会先调用 `deleteManaged` 或 `deleteManagedBranch`。旧分支一旦不再受管理，绑定了旧工作区的会话会删不掉。

技术目标：

1. 删除旧名字检测和三端提示，启动路径不再扫描旧目录。
2. 删除旧路径改写，读写按调用方给出的原路径处理。
3. 检查点只读写 `refs/agentcode/checkpoints`。
4. 产品删除和回滚只认 `agentcode/` 分支。已登记且路径仍在的旧隔离工作区，继续按现有会话路径打开。
5. Web 删除绑定了非 `agentcode/` 分支的会话时，跳过工作区和分支删除，只删会话记录，并提示用 Git 清理。
6. 保留残留 `.codeauto` 的搜索排除、直接读取拒绝和 `.gitignore` 忽略。
7. 测试改为证明“不再兼容”和“残留目录仍受保护”。

非目标：自动迁移或删除用户磁盘上的旧目录；改写用户仓库里已有的旧引用或旧分支；重做循环、工具、权限、模式或配置格式；改写更名历史文档。

## 2. 设计约束

1. 复用现有分层。路径规则继续留在 `fs` 和 `WorkspaceFileAccess`。检查点和 Worktree 继续留在 `git`。三端只删提示接线，不各自补一套旧名逻辑。
2. 不新建“去兼容专用包”。删除 `LegacyNameNotice` 和 `LegacyProjectPath` 后，不留空壳转发类。
3. 残留 `.codeauto` 继续留在 `PathRuleService` 与 `WorkspaceFileAccess` 的内置排除名单中。排除只为挡住密钥，不表示运行时还会读取旧配置。
4. 路径比较继续走 `CanonicalPath`。去掉映射后，越界、受保护、文件不存在仍按现有失败关闭。
5. Git 调用继续走 `GitProcessRunner`。
6. 注释一律中文。类型名、方法名、命令和对外协议保持原样。
7. 测试通过公共接口验证行为。证明旧名字不生效、残留目录受保护时，测试输入可以继续写出 `.codeauto` 和 `CODEAUTO_*`。
8. 实现时同步更新 `design-standards.md` 第 6.9 条：残留 `.codeauto` 继续排除和拒绝直接读取，并写明这是防护，不是兼容读取。先改规范并记录，再改代码。
9. 旧公共构造器和方法尽量保留。`GET /api/state` 去掉 `legacyNameNotice` 字段；Web 页面同步不再读取该字段。
10. Web 删除会话的成功响应增加提示字段，页面用现有状态条展示。不新做一套通知机制。

### 2.1 命名约定

| 类别 | 本期之后 |
| --- | --- |
| 项目目录 | 只认 `.agentcode` |
| 残留旧目录 | `.codeauto` 只出现在排除名单、受保护路径和 `.gitignore` |
| 检查点引用 | 只认 `refs/agentcode/checkpoints` |
| Worktree 可管理分支 | 只认 `agentcode/` |
| 会话里已保存的旧分支名 | 作为普通字符串保留，不因此获得删除权限 |

### 2.2 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 旧名字提示 | `LegacyNameNotice` 接到 CLI / TUI / Web / 无头 | 删除检测类和全部接线 |
| Web 状态 | `GET /api/state` 返回 `legacyNameNotice` | 去掉该字段和页面提示条 |
| Web 启动目录 | `startupCwd` 只为旧名字检测保留 | 若无其它调用方，一并删除 |
| 旧路径改写 | `WorkspaceFileAccess` 读写前调用 `LegacyProjectPath` | 删除改写，按原路径解析 |
| 检查点列表 | 合并新旧引用 | 只列 `refs/agentcode/checkpoints` |
| 检查点父节点 | 新引用不存在时接旧引用尖端 | 只接新引用 |
| Worktree 删除和回滚 | `agentcode/` 与 `codeauto/` 都可管理 | 只认 `agentcode/` |
| Web 删除会话 | 先删绑定工作区或分支，失败则会话保留 | 非 `agentcode/` 分支跳过工作区删除，只删会话并提示 |
| 残留目录防护 | 搜索排除、直接读取拒绝、`.gitignore` 忽略 | 保持 |
| 现行说明 | `CHANGELOG.md` 仍写启动时提示旧名字 | 改成不再提示，旧名不再兼容 |

## 3. 总体结构

```mermaid
flowchart TD
  launch[AgentCodeCli / TUI / Web / 无头] --> assemble[RuntimeAssembler]
  assemble --> home[RuntimeConfig.homeDir]
  assemble --> project[RuntimeConfig.projectDir]
  assemble --> ignore[PathRuleService 读取 .agentcodeignore]
  assemble --> paths[WorkspaceFileAccess]
  paths --> protect[排除并拒绝残留 .codeauto]
  assemble --> git[GitCheckpointService / GitWorktreeService]
  git --> newRef[只认 refs/agentcode/checkpoints]
  git --> newBranch[删除和回滚只认 agentcode/]
  webDelete[Web 删除会话] --> branchCheck{绑定分支是 agentcode/?}
  branchCheck -->|是| deleteWt[按现有规则删除工作区]
  branchCheck -->|否| skipWt[跳过工作区删除]
  deleteWt --> deleteRecord[删除会话记录]
  skipWt --> deleteRecord
```

启动顺序固定为：解析参数 → 解析工作区 → 装配运行时 → 进入对应界面。不再插入旧名字检测。

```mermaid
sequenceDiagram
  participant UI as CLI / TUI / Web / 无头
  participant Access as WorkspaceFileAccess
  participant Rules as PathRuleService
  participant Disk as 工作区文件
  UI->>Access: 读取调用方给出的路径
  Access->>Rules: 按原路径做越界和保护检查
  alt 路径落在残留 .codeauto
    Rules-->>UI: 该路径受保护，不能访问
  else 路径不存在
    Disk-->>UI: 文件不存在
  else 路径可读
    Disk-->>UI: 返回文件内容
  end
```

```mermaid
sequenceDiagram
  participant Page as Web 页面
  participant API as AgentCodeWebServer
  participant Git as GitWorktreeService
  participant Store as SessionStore
  Page->>API: DELETE /api/sessions/{id}
  alt 绑定分支以 agentcode/ 开头
    API->>Git: deleteManaged 或 deleteManagedBranch
    Git-->>API: 删除工作区和分支
  else 绑定分支不是 agentcode/ 或没有分支
    API-->>API: 跳过工作区删除
  end
  API->>Store: 删除会话记录
  API-->>Page: 返回状态；若跳过了旧工作区，带上 Git 清理提示
  Page->>Page: 用现有状态条展示提示
```

## 4. 模块设计

### 4.1 删除旧名字提示

删除 `com.agentcode.config.LegacyNameNotice`。

调用方同步拆除：

| 位置 | 现状 | 本期动作 |
| --- | --- | --- |
| `AgentCodeCli` | 启动后检测，CLI / Web 写标准错误，TUI 交给界面 | 删除检测和输出 |
| `HeadlessRunner` | 提示写到标准错误 | 删除检测和输出 |
| `TuiApp` | `showLegacyNameNotice`，首屏显示一次 | 删除字段、方法和首屏展示 |
| `AgentCodeWebServer` | `/api/state` 写入 `legacyNameNotice`；`startupCwd` 只服务该检测 | 去掉字段；`startupCwd` 无其它用途则删除 |
| `web/index.html`、`web/app.js`、`web/styles.css` | 顶部可关闭提示条 | 删除节点、脚本和样式 |

无头标准输出本来就不包含该提示。删除后，标准错误也不再出现旧名字提示。

### 4.2 删除旧路径改写

删除 `com.agentcode.fs.LegacyProjectPath`。`WorkspaceFileAccess.resolveReadable` 和 `resolveWritable` 不再改写路径。

处理顺序保持现状，只去掉映射：

1. 空路径按现有规则处理。
2. 用 `CanonicalPath` 解析到当前工作区。
3. 越界则失败关闭。
4. 命中残留 `.codeauto` 或 `.agentcode` 排除目录时，按受保护路径拒绝。`.agentcode/compacted`、`.agentcode/bullets`、`.agentcode/reflections` 的可读例外不变。
5. 文件不存在时，返回现有“文件不存在”错误。

因此：

- 项目旧目录已改名为 `.agentcode` 后，再读 `.codeauto/compacted/x.md`，按文件不存在处理，不会打开新目录里的同名文件。
- 残留 `.codeauto` 仍在时，直接读取继续提示路径受保护。

### 4.3 检查点只认新引用

`GitCheckpointService` 删除 `LEGACY_CHECKPOINT_REF`。

- `createCheckpoint`：父节点只取 `refs/agentcode/checkpoints`。新引用不存在时，新检查点不接 `refs/codeauto/checkpoints`。
- `listCheckpoints`：只读取 `refs/agentcode/checkpoints`。
- 按哈希恢复仍走现有 `git checkout <hash>`。列表不再展示旧引用里的检查点。
- 新检查点仍只更新 `refs/agentcode/checkpoints`。不删除用户仓库里已有的旧引用。

### 4.4 Worktree 只管理新前缀

`GitWorktreeService.managedBranch` 只判断 `agentcode/` 前缀。判断前先做空值检查，避免空分支名导致失败。

- 新建分支逻辑保持现状：缺省 `agentcode/session-<id>`，其它名字自动补 `agentcode/`。
- `deleteManaged`、`deleteManagedBranch` 遇到 `codeauto/` 时，抛出现有拒绝，文案改为只提 `agentcode/`。
- `rollbackCreated` 只回滚 `agentcode/session-` 分支。新建失败回滚仍只处理本次创建的 `agentcode/` 分支。
- `SessionWorkspace` 继续按会话里保存的工作区路径判断是否已登记。路径仍在就可以打开，不因为分支名是 `codeauto/` 而拒绝进入。
- 不从 `~/.codeauto/worktrees` 重新登记隔离工作区。
- TUI 删除会话目前只删会话文件，不删工作区，保持现状。

### 4.5 Web 删除旧隔离会话

`AgentCodeWebServer.deleteSession` 现在的顺序是：若工作区路径还在，调用 `deleteManaged`；否则若还记着分支名，调用 `deleteManagedBranch`；成功后才删会话记录。

本期改为：

1. 会话仍在运行，或仍有子分支时，继续按现有规则拒绝删除。
2. 若 `gitBranch` 以 `agentcode/` 开头，继续走现有 `deleteManaged` / `deleteManagedBranch`。
3. 若绑定了工作区或分支，但分支为空或不是 `agentcode/` 开头，跳过工作区和分支删除。
4. 然后删除会话记录。
5. 若第 3 步跳过了旧工作区，成功响应增加提示字段，文案为：`会话已删除。旧工作区需自行用 Git 清理。`
6. 页面删除成功后，用现有 `showRailStatus` 展示该提示。没有该字段时，保持现在的静默刷新。

这样旧会话能删掉，产品也不会去删 `codeauto/` 分支。残留工作区由使用者用 Git 清理。

### 4.6 保留防护

下面这些保持不动：

- `PathRuleService.EXCLUDED_DIRS` 和 `WorkspaceFileAccess.EXCLUDED_DIRS` 继续包含 `.codeauto`。
- 搜索、列目录、仓库摘要继续跳过残留 `.codeauto`。
- 直接读取残留 `.codeauto` 下的文件，继续返回“该路径受保护，不能访问。”
- `.gitignore` 继续忽略 `.codeauto-test/`，以及 `.codeauto/` 下的 compacted、reflections、bullets、evaluation、undo、`settings.json`、`mcp.json`、`mcp-tokens.json`。

防护代码可以继续出现 `.codeauto` 字样。

### 4.7 文档、规范和测试夹具

- `CHANGELOG.md` 把“启动时若发现旧名字，会提示一次自行改名”改成：旧名字不再提示，也不再兼容路径改写、旧检查点和旧分支管理。
- `design-standards.md` 第 6.9 条保留残留 `.codeauto` 排除和拒绝读取，并写明这是防护。
- `instruction/agentcode-detailed.md`、README、Web 工作台说明当前没有旧名兼容描述，不借本期改写更名历史文档。
- 第五期、第六期设计里“不清理旧名提示”的当时非目标保留原文。
- 测试里仅用于举例的 `test@codeauto.local`、变量名 `codeautoHome` 改为 AgentCode 名字。
- `SessionStoreTest` 里仅作为落盘样例的 `codeauto/session-child01` 改为 `agentcode/session-child01`。会话存储继续原样保存调用方给出的分支名。

## 5. 失败策略

| 失败 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- |
| 只有旧环境变量或旧 settings | 按未配置处理；真正调模型时中文提示新变量和新路径 | 启动可继续，模型调用失败 |
| 启动时旧目录仍在 | 与没有旧目录时相同，不再提示旧名字 | 继续 |
| 读取 `.codeauto/...` 且旧目录已不在 | 文件不存在 | 本轮继续，工具返回错误 |
| 直接读取仍在的 `.codeauto/settings.json` | 该路径受保护，不能访问 | 本轮继续，工具返回错误 |
| 搜索扫到残留 `.codeauto` | 结果中不出现该目录内容 | 继续 |
| 只有旧检查点引用 | 列表为空，沿用现有“No checkpoints found”说明 | 继续 |
| 删除 `codeauto/` 分支 | 只能删除 `agentcode/` 命名空间中的分支 | 不删除 |
| Web 删除绑定了旧隔离工作区的会话 | 会话记录已删除，状态条提示旧工作区需自行用 Git 清理 | 会话删除完成，工作区留在磁盘 |
| Web 删除 `agentcode/` 隔离会话但工作区删除失败 | 沿用现有错误，会话记录保留 | 不删除会话 |
| 已登记旧隔离工作区路径还在 | 当前会话继续使用该工作区 | 继续 |
| 会话绑定的工作区路径已不在 | 沿用现有“Session worktree is unavailable” | 不进入该工作区 |
| 新检查点写入失败 | 保持现状：只记日志，不阻断本轮 | 继续 |

## 6. 调用方影响

| 调用方 | 影响 |
| --- | --- |
| CLI / TUI / Web / 无头 | 启动时不再出现旧名字提示 |
| `GET /api/state` | 不再返回 `legacyNameNotice` |
| `DELETE /api/sessions/{id}` | 旧隔离会话可删；成功响应可能带 Git 清理提示 |
| Web 页面删除会话 | 读取提示字段，并用现有状态条展示 |
| `WorkspaceFileAccess`、读写工具 | 不再改写 `.codeauto/...` |
| `CheckpointTool` | 列表只来自新引用 |
| `GitWorktreeService` 的直接删除入口 | 不能再从产品里删除 `codeauto/` 分支 |
| `SessionWorkspace` | 仍按已登记路径打开旧隔离工作区 |
| TUI 删除会话 | 仍只删会话文件 |
| 测试 | 兼容用例改为拒绝用例；举例用的旧名字改为 AgentCode |
| 使用者脚本 | 无新命令；若仍依赖旧路径自动打开，会看到文件不存在 |

## 7. 实现顺序

1. 更新 `design-standards.md` 第 6.9 条并记录：残留 `.codeauto` 继续防护，不再把它写成兼容读取。
2. 删除 `LegacyNameNotice` 及 CLI、TUI、Web、无头接线，去掉 Web 提示条和 `/api/state` 字段。
3. 删除 `LegacyProjectPath`，让 `WorkspaceFileAccess` 按原路径解析。
4. 改 `GitCheckpointService`，列表和父节点都只认新引用。
5. 改 `GitWorktreeService`，删除和回滚只认 `agentcode/`。
6. 改 Web `deleteSession` 和页面提示，保证旧隔离会话能删掉。
7. 更新 `CHANGELOG.md`、测试夹具和兼容测试。
8. 跑全量测试。

前一步未完成时，不开始后一步的行为验收。

## 8. 测试方案

新增或调整的测试至少覆盖：

| 编号 | 场景 | 主要落点 |
| --- | --- | --- |
| T1 | 只设置 `CODEAUTO_AUTH_TOKEN` 时，配置中的 Key 为空 | `ConfigLoader` |
| T2 | 只存在 `.codeautoignore` 时，忽略规则不生效 | `PathRuleService` |
| T3 | 搜索和列目录不会返回残留 `.codeauto/settings.json` 或 `.agentcode/settings.json` 的内容 | `PathRuleService`、`GrepFilesTool` |
| T4 | 只存在 `.codeauto/mcp.json` 或 `hooks.json` 时，MCP / Hooks 不加载 | `McpService`、`HookService` |
| T5 | 直接读取残留 `.codeauto/settings.json` 时，提示路径受保护 | `ReadFileTool` |
| T6 | 项目 `.codeauto` 已改名为 `.agentcode` 后，读取 `.codeauto/compacted/x.md` 或对应绝对路径，按文件不存在处理 | `WorkspaceFileAccess`、`ReadFileTool` |
| T7 | 工作区存在 `.codeauto` 时，无头标准错误不再出现旧名字提示，标准输出仍只有任务结果 | `HeadlessRunner` |
| T8 | 只有旧检查点引用时列表为空；写入新检查点后列表不含旧哈希，且新检查点的父节点不是旧引用尖端 | `GitCheckpointService` |
| T9 | 新建 Worktree 分支前缀为 `agentcode/`；删除 `codeauto/` 分支被拒绝；已登记且路径仍在的旧工作区仍能按路径识别 | `GitWorktreeService` |
| T10 | Web 删除绑定了 `codeauto/` 分支的会话时，会话记录消失，工作区目录仍在，响应包含 Git 清理提示 | `AgentCodeWebServer` |
| T11 | 全量 `mvn clean test` 通过 | 全部测试 |

手工验收按产品设计第 7 节执行。技术设计确认前不开始实现，也不做这些验收。

## 9. 评审记录

- 0.1：根据已确认的产品设计 0.2 写出初稿。
- 0.2：对照 Web 删除会话接线，补上旧隔离会话只删记录、跳过旧工作区，以及成功后的 Git 清理提示。对应产品设计 0.3 已确认。
- 0.2：使用者确认，标为正式稿。
