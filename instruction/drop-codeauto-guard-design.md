# AgentCode 去掉残留 `.codeauto` 防护产品设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.3 |
| 日期 | 2026-12-27 |
| 对应计划 | 更名收尾的后续清理，不占用第七期功能条目 |
| 前序设计 | [drop-legacy-codeauto-design.md](drop-legacy-codeauto-design.md)（0.3 正式稿） |
| 对应技术设计 | [drop-codeauto-guard-technical-design.md](drop-codeauto-guard-technical-design.md) |

本文只写产品行为。先用一条短路径让人快速看完，再用约定、分项说明和图补细节。类名、接口和装配方式留给技术设计。

本期确认后，取代去掉旧名兼容正式稿第 4 节“必须留下的防护”里关于搜索排除和直接读取拒绝的约定。运行时仍然不读取旧目录、不改写旧路径。`.gitignore` 继续忽略残留 `.codeauto` 下的本地配置和 Token。

## 1. 这一期解决什么

去掉旧名兼容之后，产品已经不再提示、改写或管理旧名字。`WorkspaceFileAccess` 和 `PathRuleService` 的内置排除名单里还留着 `.codeauto`。这层名单会让搜索跳过旧目录，也会让直接读取提示路径受保护。

使用者已经删掉本机 `~/.codeauto`。项目里如果也不再保留旧目录，这两处旧名字就只剩防护用途。本期按“旧目录按普通目录处理”收尾：

1. 搜索、列目录、仓库摘要、指令扫描、Web 预览、直接读取和改文件，不再因为路径里有 `.codeauto` 就跳过或拒绝。
2. 运行时仍然只从 `.agentcode`、`.agentcodeignore` 和 `AGENTCODE_*` 读取配置。旧目录里的 `settings.json`、`mcp.json`、`hooks.json` 不会重新变成有效配置。
3. `.agentcode` 继续按现有规则排除和保护。`.gitignore` 继续忽略残留 `.codeauto` 下的本地配置、Token 和评估文件，避免误提交。

五种模式、审批、Diff、检查点、会话恢复和无头失败关闭都保持现状。变的是：残留 `.codeauto` 不再享受目录级特殊保护。

| 能力 | 回答的问题 | 作用点 |
| --- | --- | --- |
| 普通目录处理 | 搜索、读取和改文件还会不会因为旧目录名而特殊对待 | 搜索、列目录、仓库摘要、指令扫描、Web 预览、直接读取、改文件 |
| 配置边界 | 旧 `settings.json` 会不会重新生效 | 启动配置、MCP、Hooks |
| 提交防护 | 残留密钥会不会进 `git status` | `.gitignore` |

```mermaid
flowchart TD
  openWs[打开工作区] --> searchRead[搜索 列目录 摘要 指令扫描 预览 读取或改文件]
  searchRead --> name{路径落在 .agentcode?}
  name -->|是| keepProtect[继续按现有规则排除或保护]
  name -->|否| ordinary[按普通项目路径处理]
  ordinary --> leftover{文件是残留 .codeauto 下的配置或 Token?}
  leftover -->|是| readable[可以搜到或读到 但不当成 AgentCode 配置]
  leftover -->|否| readable
  gitStatus[查看待提交列表] --> ignore[残留配置和 Token 仍被 Git 忽略]
```

## 2. 用户怎么完成一次使用

1. 在项目目录运行 `agentcode`、`agentcode --tui` 或 `agentcode --web`。
2. 配置、会话、MCP、Hooks 和忽略规则仍只从新名字读取。
3. 如果工作区里还留着 `.codeauto/`，搜索、列目录、仓库摘要和 Web 预览都可以看到其中的普通文件。直接读取 `settings.json` 这类文件时，按普通文件打开，不再提示“该路径受保护”。改这些文件仍走现有审批和 Diff 确认。
4. 如果残留目录里还有嵌套的 `AGENTS.md`，按普通项目指令加载。根目录的 `CLAUDE.md` 和 `AGENTS.md` 规则不变。
5. 读到旧配置内容，也不表示产品已经改回读取旧目录。要沿用配置，仍需把内容放到 `~/.agentcode/settings.json` 或项目 `.agentcode/settings.json`。旧目录里的 MCP 和 Hooks 文件继续不加载。
6. 需要清理时，使用者自己删除或移走残留 `.codeauto`。程序不复制、不改名、不删除这些目录。

失败时用户要能看懂下一步：

- 读取已经不存在的 `.codeauto/...` 时，提示文件不存在。改读 `.agentcode/...` 下的对应文件，或重新生成产物。
- 搜索扫到残留 `.codeauto/settings.json` 时，结果里可以出现该文件。不要把其中的 Token 写进对话或提交；需要时自行删除旧文件。
- 只把 Key 留在残留 `.codeauto/settings.json` 里时，产品仍视为尚未配置 Key。缺 Key 提示只写新变量和新路径。
- `.agentcode/settings.json` 和残留 `.codeauto/settings.json` 都不会出现在 `git status` 的待提交列表里。

## 3. 去掉哪些防护

| 对象 | 现在 | 本期之后 |
| --- | --- | --- |
| 搜索、列目录、仓库摘要、指令扫描、Web 预览 | 跳过残留 `.codeauto` | 按普通目录处理 |
| 直接读取残留 `.codeauto` 下的文件 | 提示路径受保护 | 文件在就按普通文件读取；文件不在就提示不存在 |
| 改残留 `.codeauto` 下的文件 | 读不到，通常也不会去改 | 按普通文件走现有审批和 Diff 确认 |
| `.agentcode` 排除和保护 | 搜索排除；配置、Token、MCP、评估拒绝直接读取；压缩产物等现有可读例外保持 | 保持现状 |
| 运行时读取旧配置 | 不读取 | 继续不读取 |
| `.gitignore` 中的残留 `.codeauto` 规则 | 忽略本地配置、Token、评估等 | 保持忽略 |

```mermaid
flowchart TD
  readPath[读取或预览某个路径] --> agentDir{落在 .agentcode?}
  agentDir -->|是| currentRule[沿用现有保护或可读例外]
  agentDir -->|否| exists{文件存在?}
  exists -->|否| missing[文件不存在]
  exists -->|是| ordinaryRead[按普通文件读取]
  loadConfig[加载配置 MCP Hooks] --> onlyNew[只读新名字]
  scanAgents[扫描嵌套 AGENTS.md] --> ordinaryScan[残留旧目录按普通子目录扫描]
```

敏感文件规则保持现状。`.env`、`*.pem` 这类文件无论放在哪个目录，仍按现有敏感文件规则处理。`.codeauto/settings.json` 不再因为目录名被拒绝，但它也不是敏感文件名单里的名字。

## 4. 必须保持不变的边界

- 运行时不读取 `~/.codeauto`、项目 `.codeauto/`、`.codeautoignore` 和 `CODEAUTO_*`。
- 不把 `.codeauto/...` 改写到 `.agentcode/...`。
- 不自动删除用户磁盘上的旧目录。
- `.agentcode` 的搜索排除、直接读取保护和可读例外保持现状。
- `.gitignore` 继续忽略 `.codeauto-test/`，以及 `.codeauto/` 下的 compacted、reflections、bullets、evaluation、undo、`settings.json`、`mcp.json`、`mcp-tokens.json`。

本期之后，生产代码的内置排除名单不再包含 `.codeauto`。测试输入、`.gitignore`、`CHANGELOG.md`、设计规范和历史设计文档可以继续出现这个旧目录名。

## 5. 失败时用户看到什么

| 情况 | 用户看到什么 | 下一步 |
| --- | --- | --- |
| 读取已不存在的 `.codeauto/...` | 文件不存在 | 改读 `.agentcode/...`，或重新生成产物 |
| 读取仍在的 `.codeauto/settings.json` | 文件内容 | 不要把 Token 写进对话；沿用配置时改放到新路径；清理时自行删除旧文件 |
| 搜索、列目录、仓库摘要或 Web 预览扫到残留 `.codeauto` | 结果里可以出现该目录下的普通文件 | 需要清理时自行删除或移走旧目录 |
| 残留 `.codeauto` 下还有嵌套 `AGENTS.md` | 该文件按普通项目指令进入提示 | 不需要时自行删除或移走旧目录 |
| 只有旧目录配置，没有新配置 | 尚未配置 Key，并指出新变量和新配置路径 | 设置 `AGENTCODE_AUTH_TOKEN`，或写入 `~/.agentcode/settings.json` |
| 查看 `git status` | 残留 `.codeauto/settings.json` 等仍不出现在待提交列表 | 继续由使用者自行清理旧目录 |

## 6. 验收场景

1. 工作区里有残留 `.codeauto/settings.json` 时，搜索、列目录、仓库摘要和 Web 预览可以返回该路径；直接读取可以打开该文件。改这个文件仍走现有审批。
2. 同一工作区里，产品仍不把该文件当作 AgentCode 配置，也不加载旧目录里的 MCP 和 Hooks。只保留旧配置时，缺 Key 提示只写新变量和新路径。
3. 残留 `.codeauto` 下如果有嵌套 `AGENTS.md`，按普通项目指令加载。
4. 项目 `.codeauto` 已不在时，读取 `.codeauto/compacted/x.md` 仍按文件不存在处理，不会打开 `.agentcode/compacted/x.md`。
5. `.agentcode/settings.json` 继续不能被搜索列出，直接读取仍提示路径受保护。压缩产物、Bullet 和反思的现有可读例外保持不变。
6. `.agentcode/settings.json` 和残留 `.codeauto/settings.json` 都不会出现在 `git status` 的待提交列表里。
7. 全量测试通过。`WorkspaceFileAccess` 和 `PathRuleService` 的内置排除名单不再包含 `.codeauto`。

## 7. 非目标

- 不自动删除用户磁盘上的 `.codeauto`。
- 不恢复旧路径改写、旧检查点合并或旧分支管理。
- 不把残留 `.codeauto/settings.json` 重新接回配置加载。
- 不改 `.gitignore` 里为防止误提交而保留的旧路径忽略规则。
- 不改写更名正式稿和去掉旧名兼容正式稿的历史结论。
- 不在产品设计确认前写技术设计，也不在技术设计确认前改代码。

## 8. 已确认

1. 搜索、列目录、仓库摘要、指令扫描、Web 预览、直接读取和改文件，不再因为路径里有 `.codeauto` 就跳过或拒绝。改文件仍走现有审批。
2. 运行时继续不读取旧目录配置，也不加载旧目录里的 MCP 和 Hooks。
3. 残留旧目录里的嵌套 `AGENTS.md` 按普通项目指令加载。
4. `.agentcode` 的现有排除和保护保持不变。
5. `.gitignore` 继续忽略残留 `.codeauto` 下的本地配置和 Token。
6. 本期取代去掉旧名兼容正式稿里“残留目录继续排除搜索、拒绝直接读取”的约定。

## 9. 评审记录

- 0.1：按“本机旧用户目录已删除，内置排除名单不再保留 `.codeauto`”起草。写明旧配置不会重新生效，`.gitignore` 继续防止误提交。
- 0.2：评审补上 Web 预览、仓库摘要和嵌套 `AGENTS.md` 扫描都改走普通目录规则；写明旧 MCP / Hooks 仍不加载；收窄“源码不再出现旧目录名”的验收范围。
- 0.3：复评补上改残留旧目录文件也按普通路径处理，但仍走现有审批和 Diff 确认。
- 0.3：使用者确认，标为正式稿。
