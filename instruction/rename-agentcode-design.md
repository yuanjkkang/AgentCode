# AgentCode 更名产品设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 1.0 |
| 日期 | 2026-12-26 |
| 对应计划 | 产品更名，不占用第五期功能条目 |
| 对应技术设计 | [rename-agentcode-technical-design.md](rename-agentcode-technical-design.md) |

本文只写产品行为。先用一条短路径让人快速看完，再用约定、分项说明和图补细节。类名、包迁移和装配方式留给技术设计。

## 1. 这一期解决什么

产品现在对外叫 CodeAuto，命令是 `codeauto`，Java 包是 `com.codeauto`，配置目录是 `.codeauto`。GitHub 仓库目前叫 `CodeAgent`。准备删除旧仓库并新建时，产品名统一为 **AgentCode**。

这一期只做更名，不改循环、工具、权限、模式和界面流程。用户原来怎么审批、怎么切模式，更名后仍走同一条主路径。变的是名字、命令和落盘位置。

旧命令、旧目录、旧环境变量、旧忽略文件和旧系统属性全部停用，程序不再读取，也不再提供兼容入口。使用者如果要沿用旧数据，必须自己把目录和环境变量改成新名字。

| 对外名称 | 现在 | 更名后 |
| --- | --- | --- |
| 产品名 | CodeAuto | AgentCode |
| 命令 | `codeauto` | `agentcode` |
| Java 包 | `com.codeauto` | `com.agentcode` |
| Maven 坐标 | `com.codeauto:codeauto` | `com.agentcode:agentcode` |
| 用户目录 | `~/.codeauto` | `~/.agentcode` |
| 项目目录 | `.codeauto/` | `.agentcode/` |
| 忽略文件 | `.codeautoignore` | `.agentcodeignore` |
| 环境变量前缀 | `CODEAUTO_` | `AGENTCODE_` |
| 系统属性 | `codeauto.home` | `agentcode.home` |
| 发布包名称 | `CodeAuto` / `codeauto-*.jar` | `AgentCode` / `agentcode-*.jar` |
| GitHub 仓库 | `yuanjkkang/CodeAgent` | `yuanjkkang/AgentCode` |

```mermaid
flowchart TD
  startNode[用户启动 AgentCode] --> readNew[只读新目录和新环境变量]
  readNew --> leftover{发现旧目录或旧变量?}
  leftover -->|是| hint[提示一次：旧名字已停用，需要的话请自行改名]
  leftover -->|否| run[进入 CLI TUI Web 或无头任务]
  hint --> run
  run --> write[配置和会话只写到新位置]
```

## 2. 用户怎么完成一次更名后的使用

1. 在项目目录运行 `agentcode`、`agentcode --tui` 或 `agentcode --web`。
2. 界面标题、帮助文本、恢复提示都显示 AgentCode。
3. 配置、会话、MCP、Hooks 和忽略规则只从新名字读取：`~/.agentcode`、项目 `.agentcode/`、`.agentcodeignore`、`AGENTCODE_*`。
4. 无头任务使用 `agentcode -p "..."`。
5. 如果还要沿用以前的数据，使用者自己完成下面这些改名，程序不代为复制：
   - `~/.codeauto` 改为 `~/.agentcode`
   - 项目 `.codeauto/` 改为 `.agentcode/`
   - `.codeautoignore` 改为 `.agentcodeignore`
   - `CODEAUTO_*` 改为 `AGENTCODE_*`

失败时用户要能看懂下一步：

- 再运行 `codeauto` 时，系统按找不到命令处理。文档和帮助只写 `agentcode`。
- 只设置了 `CODEAUTO_AUTH_TOKEN`，或用户目录里只有 `~/.codeauto/settings.json` 时，视为尚未配置 Key。真正调用模型时仍按原来的缺 Key 策略失败。提示用中文写明现在要设置 `AGENTCODE_AUTH_TOKEN`，或把配置放到 `~/.agentcode/settings.json`。`--mock` 和原来不需要 Key 也能启动的路径保持不变。
- 使用 `--resume` 恢复旧会话编号，或恢复“最近一次会话”但新目录里没有会话时，明确说找不到，并指出会话现在保存在 `~/.agentcode`。
- 启动时如果发现 `~/.codeauto`、项目 `.codeauto/`、`.codeautoignore` 或 `CODEAUTO_*` 还在，提示一次：这些旧名字已经停用，需要沿用时请按上面的清单改成新名字。提示只列出旧名字，不打印 Key、Token 或配置内容。
- CLI 把这条提示写到标准错误。TUI 在首屏或状态区显示一次。Web 在启动它的终端和页面上都显示一次。无头任务的标准输出仍只有任务结果。

## 3. 更名范围

### 3.1 必须改到用户能看见的名字

- 产品名、窗口标题、Web 品牌、帮助和错误文案。
- 启动命令、`bin` 脚本名、恢复会话提示。脚本改为 `bin/agentcode` 和 `bin/agentcode.bat`，删除 `bin/codeauto` 和 `bin/codeauto.bat`。
- 发布脚本、JAR 文件名和安装包名称改为 AgentCode / agentcode。
- README、详细说明、安全说明、设计规范、当前计划、主流程说明、Web 指南和各期设计文档里的产品名。`instruction/codeauto-detailed.md` 改名为 `instruction/agentcode-detailed.md`。历史结论不改写，只替换产品名、命令名和路径名。
- `AGENTS.md`、`CLAUDE.md` 和 `.cursor/rules` 里的产品名。
- 环境变量说明：`AGENTCODE_AUTH_TOKEN`、`AGENTCODE_BASE_URL`、`AGENTCODE_MODEL`、`AGENTCODE_HOME`、`AGENTCODE_SEARCH_URL`、`AGENTCODE_CLI_CHARSET` 等。
- 项目内配置位置：`.agentcode/settings.json`、`.agentcode/mcp.json`、`.agentcode/hooks.json`。
- 忽略文件名：`.agentcodeignore`。
- Web 工作台和介绍页里的 GitHub 链接，改到 `https://github.com/yuanjkkang/AgentCode`。
- `.gitignore` 改为忽略 `.agentcode/` 下的本地配置、Token、会话附属数据和评估文件，并忽略 `.agentcode-test/`。同时继续忽略残留的 `.codeauto/` 和 `.codeauto-test/`，避免旧密钥被误提交。程序不再读取这些旧文件。
- `CHANGELOG.md` 记下这次更名，以及旧名字已经停用。

### 3.2 代码和仓库内部一起改

- Java 包从 `com.codeauto` 迁到 `com.agentcode`。
- 带产品名的类型一起改，例如 `CodeAutoCli` 改为 `AgentCodeCli`，`CodeAutoWebServer` 改为 `AgentCodeWebServer`。
- 测试包名、临时目录前缀和系统属性改为 `agentcode.home`。
- 本仓库自己的 `.codeauto/skills` 迁到 `.agentcode/skills`。这是仓库内容搬家，不是运行时兼容。
- Web 里会话分支默认前缀从 `codeauto/` 改为 `agentcode/`。已经存在的旧分支不改名。
- MCP 客户端名称改为 `agentcode`。

### 3.3 明确不改

- 工具名、工具参数、五种模式、审批按钮和会话文件内部字段。
- 已确认的各期产品行为。
- 本地工作区文件夹现在叫 `CodeAuto`。文件夹改名由使用者自己做，程序不依赖这个文件夹名。
- 不自动把用户磁盘上的 `.codeauto` 复制或改名为 `.agentcode`。
- 不自动删除用户磁盘上的旧目录。
- 不在这一期删除 GitHub 旧仓库，也不自动创建新仓库。仓库删除和推送等更名完成、并且使用者明确要求后再做。

## 4. 停用约定

更名后只认新名字。旧名字既不作为入口，也不作为回退。

| 对象 | 更名后 |
| --- | --- |
| 命令 `codeauto` | 不再提供 |
| `~/.codeauto`、项目 `.codeauto/` | 不再读取，也不再写入 |
| `.codeautoignore` | 不再读取 |
| `CODEAUTO_*` | 不再读取 |
| `codeauto.home` | 不再读取 |
| 旧目录中的会话 | 不再列出，也不能 `--resume` |

配置缺失或损坏时仍失败关闭。提示只写新路径和新变量名；如果同时发现旧名字还在，补一句旧名字已停用。

### 4.1 使用者自行改名之后

旧目录已经不在、对应内容已经出现在新目录时，按搬家后的数据处理，不再把它当成旧名字兼容：

- 新目录里的会话可以列出和恢复。
- 旧会话正文里如果还写着 `.codeauto/compacted/...`、`.codeauto/bullets`、`.codeauto/reflections` 这类路径，只要旧目录已经不存在、新目录里有对应文件，就打开新目录下的同一相对路径。
- 如果旧目录还在，即使新目录也在，仍然不读旧目录，只提示旧名字已停用。

```mermaid
flowchart TD
  resume[恢复一条已迁到新目录的旧会话] --> oldPath{摘要或记忆还写着旧路径?}
  oldPath -->|否| openNew[按新路径打开]
  oldPath -->|是| oldDir{项目里旧目录还在?}
  oldDir -->|是| ignoreOld[不读旧目录，提示旧名字已停用]
  oldDir -->|否| mapped{新目录有对应文件?}
  mapped -->|有| openMapped[打开新目录下的对应文件]
  mapped -->|没有| missing[按原来的文件缺失策略处理]
```

### 4.2 检查点和已有工作区分支

这两项不是旧命令、旧目录或旧环境变量，但改名后不能让已确认的回退能力断开。

- 新检查点写到 `refs/agentcode/checkpoints`。
- 列出或恢复检查点时，同时查看 `refs/agentcode/checkpoints` 和已有的 `refs/codeauto/checkpoints`。不能因为已经写过一次新检查点，就让更名前的检查点消失。
- 已经绑定 `codeauto/` 分支的会话工作区，在会话改到新目录后仍能打开。新建分支只用 `agentcode/` 前缀。

```mermaid
flowchart TD
  need[启动或读取配置] --> onlyNew[只查找新名字]
  onlyNew --> found{新位置有有效配置?}
  found -->|有| run[继续原来的主路径]
  found -->|没有| leftover{发现旧目录或旧变量?}
  leftover -->|是| tell[说明尚未配置，并指出旧名字已停用，请改成新名字]
  leftover -->|否| normal[按原来的未配置提示处理，但文案改用新名字]
```

## 5. 验收场景

1. 运行 `agentcode --help`，看到产品名 AgentCode，命令名是 `agentcode`。
2. 运行 `agentcode --web`，页面标题和品牌是 AgentCode，GitHub 链接指向 `https://github.com/yuanjkkang/AgentCode`。
3. 仓库里不再有 `bin/codeauto` 和 `bin/codeauto.bat`。
4. 只设置 `CODEAUTO_AUTH_TOKEN`、不设置 `AGENTCODE_AUTH_TOKEN` 时，不能当作已配置 Key。真正调用模型时看到中文提示，要求改用新变量或 `~/.agentcode/settings.json`。
5. 用户目录只有 `~/.codeauto/settings.json` 时，不能用里面的模型和 Key。`agentcode --mock` 仍可启动。
6. 项目里只有 `.codeauto/mcp.json`、`.codeauto/hooks.json` 或 `.codeautoignore` 时，这些旧文件不生效。
7. 旧目录里的会话不会出现在恢复列表里。对新目录执行 `--resume` 且没有可恢复会话时，提示会话保存在 `~/.agentcode`。
8. 启动时若发现旧目录或旧环境变量，CLI / 无头在标准错误提示一次，TUI 和 Web 页面也能看到一次；提示里没有 Key 或 Token。`agentcode -p` 的标准输出仍只有任务结果。
9. 把 `~/.codeauto` 和项目 `.codeauto/` 自行改成新名字后，旧会话能恢复；摘要里原来指向 `.codeauto/compacted/...` 的产物能从 `.agentcode/compacted/...` 打开。
10. 已有仓库里只有 `refs/codeauto/checkpoints` 时，仍能列出并恢复这些检查点。之后即使已经写入 `refs/agentcode/checkpoints`，更名前的检查点仍能列出和恢复。
11. `.agentcode/settings.json`、`.agentcode/mcp.json` 这类本地配置不会出现在 `git status` 的待提交列表里。残留的 `.codeauto/settings.json` 也不会被当成待提交文件。
12. 全量测试通过。源码、README、文档、规则、启动脚本和发布脚本里，作为产品名出现的 CodeAuto / codeauto 都已换成 AgentCode / agentcode。`.gitignore` 里为防止旧密钥误提交而保留的 `.codeauto/` 忽略规则除外。

## 6. 非目标

- 不借更名重做界面、命令结构或配置格式。
- 不在这一期做第五期的三端对齐或多模型。
- 不保留旧命令、旧目录、旧环境变量的兼容读取。
- 不自动迁移或删除用户磁盘上的旧目录。
- 不在产品设计确认前改代码，也不在技术设计确认前改代码。

## 7. 已确认

1. 产品名用 **AgentCode**，包名用 **`com.agentcode`**。
2. 旧命令、旧目录、旧环境变量全部停用，不再兼容读取。
3. 使用者自行改名后，旧会话里的旧路径按新目录打开；已有检查点仍可恢复。
4. GitHub 新仓库用 **`yuanjkkang/AgentCode`**。公开还是私有，等推送前再定。

## 8. 评审记录

- 0.7：按“旧名字全部停用”改写。
- 0.8：对照现有代码补上发布包名称、三端停用提示位置、自行改名后的旧路径打开、检查点和旧工作区分支。停用提示不得带出密钥。
- 0.9：检查点列表改为合并新旧引用，避免写出第一个新检查点后旧检查点消失。
- 1.0：使用者确认，标为正式稿。
