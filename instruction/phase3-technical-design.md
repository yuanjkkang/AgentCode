# AgentCode 第三期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 正式稿 |
| 版本 | 0.14 |
| 日期 | 2026-12-25 |
| 对应产品设计 | [phase3-design.md](phase3-design.md)（0.6） |
| 对应计划条目 | P3-01 ～ P3-05 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web |
| 读者 | 实现、评审、测试 |

本文把第三期产品设计落成可实现的技术方案。产品规则以 `phase3-design.md` 为准；本文补充模块边界、接口、时序、数据链路、失败策略、调用方影响和测试方案。实现必须复用 [设计规范](design-standards.md) 中的模式和约束。权限种类的接口细节吸收已归并的 [permission-kind-technical-design.md](permission-kind-technical-design.md)。

## 1. 背景与目标

第二期已经接通模式、计划确认、路径规则和 macOS 命令隔离。当前缺口是：模型主要靠反复列目录认识仓库；`AGENTS.md` 不会进入提示；Web 仍使用不含项目指令的简化提示；MCP 同名时用户配置压过项目配置，且工具在进程启动时按启动目录注册一次；预算阈值散落在实现里；权限请求种类仍是自由文本。

技术目标：

1. 每轮按当前会话的执行工作区组装同一套系统提示：权限摘要、指令文件、仓库摘要、记忆、技能和待办。
2. 加载根目录和子目录 `AGENTS.md`。`CLAUDE.md` 的读取位置、覆盖关系和全文加载保持不变。
3. 仓库摘要默认开启，预算 2,000 token。每轮开始和工作区源文件变化后重建；同一轮后续模型请求使用重建结果。
4. MCP 按会话执行工作区合并。同名时项目配置覆盖用户配置。动态工具不进入进程级共享注册表，执行时仍受模式拦截。
5. 把分页读取、工具结果落盘、微压缩和完整压缩收成一套可核对阈值。微压缩补上 `grep_files` 和 `glob_files`。
6. 权限请求种类收成 `EDIT` 和 `COMMAND`。Web JSON 仍输出 `edit` / `command`。生产命令确认继续走第二期 `CommandApprovalPrompt`。

非目标：多模型、摘要面板、新的预算配置文件、把记忆改写到 `AGENTS.md`、子目录 `CLAUDE.md`、项目仓库保存 MCP Token、第三种权限种类、改审批文案、无头 `-p`、Hooks、子代理。

## 2. 设计约束

1. 复用现有分层。指令和提示组装留在 `instructions`。仓库摘要放在 `context`。MCP 合并留在 `mcp`。权限种类留在 `permissions`。不新建包。
2. 核心规则放在运行时和领域服务。三端只刷新提示、展示 MCP 状态和审批界面。
3. 新增依赖从外部传入。`AgentLoop` 不自己 `new` 提示组装器、仓库摘要服务或 MCP 目录。
4. 缺省失败关闭：忽略文件无法解析时，不注入项目指令和摘要，不加载项目 MCP；未知权限种类不得当成 `EDIT`。计划和只读下，MCP 动态工具在列表过滤和真正执行两处都拒绝。
5. 文件工具、摘要扫描和子目录 `AGENTS.md` 一律走 `PathRuleService` 和 `CanonicalPath`。MCP 配置文件由 `McpService` 直接读取，不走文件工具的 `decide` / `shouldSkip`。
6. 旧公共构造器和方法尽量保留。新能力通过重载或 `withXxx` 增加。`ToolContext.withXxx` 必须拷贝全部字段。
7. 不引入 JavaParser、新 HTTP 框架或新前端工程。Java 签名用现有 JDK 做保守扫描。
8. 测试通过公共接口验证行为。
9. 新增类型、方法、字段必须见名知义。注释一律中文。
10. 实现顺序按产品设计：P3-05、P3-02、P3-01、P3-03、P3-04。
11. 领域封闭判别值用枚举。协议字符串停在 Adapter 边界。本期实现完成后，把该条款补进 `design-standards.md`。
12. 生产路径调用模型必须使用带可见工具列表的三参 `ModelAdapter.next`。两参回退会丢掉本次会话的 MCP 工具。

### 2.1 命名约定

沿用现有约定。本期新增：

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 提示组装 | `*Assembler` | `SystemPromptAssembler` |
| 仓库摘要 | `RepoMap*` | `RepoMapService`、`RepoMapSnapshot` |
| MCP 会话工具 | `SessionMcp*` | `SessionMcpCatalog` |
| 权限种类 | 英文稳定值，协议小写 | `EDIT` 的 `wireName()` 为 `edit` |
| Web MCP 状态 | 现有 `/api` 风格 | `GET /api/sessions/{id}/mcp` |
| 禁止 | 把 MCP 动态工具继续注册进进程级 `ToolRegistry` | 避免 Web 多会话串工具 |

### 2.2 与现有实现的差距

| 能力 | 现状 | 第三期技术动作 |
| --- | --- | --- |
| 系统提示 | CLI / TUI 在会话开始、新建、恢复或绑定 worktree 时写入 `messages[0]`。之后不刷新。Web 使用 `"You are AgentCode..."` | 三端每轮开始前，以及同一轮后续模型请求前，由 `AgentLoop` 刷新 `messages[0]` |
| 指令加载 | `InstructionLoader.load` 只读四处 `CLAUDE.md`，不接触路径规则 | 按产品顺序插入根目录和子目录 `AGENTS.md`。忽略文件损坏时跳过项目内指令 |
| 仓库摘要 | 无 | 新增进程内共用的 `RepoMapService`，注入系统提示 |
| MCP 合并 | 先读用户配置，再读 `.mcp.json` 且不覆盖同名项。不读 `.agentcode/mcp.json` | 用户 → `.mcp.json` → `.agentcode/mcp.json`，后者覆盖前者 |
| MCP 工具注册 | `RuntimeAssembler` 启动时把 MCP 工具加进共享 `ToolRegistry` | 共享注册表只保留内置工具。每轮由 `SessionMcpCatalog` 按执行工作区提供动态工具 |
| MCP 执行 | 动态工具在共享注册表中，执行时走模式拦截 | 循环先查内置注册表，未命中再查本会话 MCP 工具，并再次做模式拦截 |
| `/mcp` | CLI 使用启动时的 `projectCwd`。TUI 使用当前 `cwd`。Web 无 MCP 状态 | 三端都按当前会话执行工作区列出合并结果、失败服务器和合并错误 |
| `/tools`、`/status` | 只统计共享注册表 | 改为内置工具加当前会话 MCP 工具 |
| 微压缩 | 名单含不存在的 `search_files`，不含 `grep_files`、`glob_files` | 改为产品列出的工具名 |
| 权限种类 | `PermissionRequest.kind` 是 `String` | 改为 `PermissionKind`。生产命令确认不改界面 |
| 循环顺序 | 先压缩，再调用模型 | 先 `reload` 路径规则并刷新提示，再压缩，再调用模型 |

`AgentLoop.requestMessages` 现在只在副本末尾追加模式约束，不改 `messages[0]`。第三期刷新的是会话里的系统提示，模式约束仍只出现在本次请求副本中。

## 3. 总体架构

```mermaid
flowchart TB
  subgraph surfaces [交互层]
    CLI[AgentCodeCli]
    TUI[TuiApp]
    WEB[AgentCodeWebServer]
  end

  subgraph factory [装配]
    ASMBL[RuntimeAssembler]
    WS[WorkspaceServices]
  end

  subgraph runtime [运行时]
    AGENT[AgentLoop]
    REG[ToolRegistry 内置工具]
    CTX[ToolContext]
  end

  subgraph prompt [提示组装]
    ASM[SystemPromptAssembler]
    INS[InstructionLoader]
    MAP[RepoMapService]
  end

  subgraph mcp [MCP]
    CAT[SessionMcpCatalog]
    SVC[McpService]
  end

  subgraph domain [领域服务]
    PATH[PathRuleService]
    PERM[PermissionManager]
    KIND[PermissionKind]
  end

  CLI --> ASMBL
  TUI --> ASMBL
  WEB --> ASMBL
  ASMBL --> WS
  ASMBL --> ASM
  ASMBL --> CAT
  WS --> MAP
  CLI --> AGENT
  TUI --> AGENT
  WEB --> AGENT
  AGENT --> ASM
  AGENT --> REG
  AGENT --> CAT
  ASM --> INS
  ASM --> MAP
  INS --> PATH
  MAP --> PATH
  CAT --> SVC
  SVC --> PATH
  CTX --> PATH
  CTX --> PERM
  PERM --> KIND
```

职责划分：

| 模块 | 对外职责 | 不负责 |
| --- | --- | --- |
| `RuntimeAssembler` | 创建并交出共用的组装器、摘要服务和 MCP 目录 | 渲染、会话消息 |
| `WorkspaceServices` | 持有该进程共用的 `RepoMapService` | 解析 MCP JSON |
| `SystemPromptAssembler` | 按执行工作区和权限摘要生成完整系统提示 | 渲染、模式约束、MCP 连接 |
| `InstructionLoader` | 按固定顺序读取指令文件，执行 `AGENTS.md` 预算截断 | 组装完整系统提示、仓库扫描、MCP |
| `RepoMapService` | 为执行工作区生成、按指纹复用和失效结构摘要 | 读文件正文给模型、改文件 |
| `McpService` | 合并配置、列出服务器状态、创建动态工具 | 决定当前会话模式；不通过文件工具读取 MCP 配置 |
| `SessionMcpCatalog` | 按执行工作区缓存合并结果，向本轮提供动态工具 | 写入共享 `ToolRegistry` |
| `AgentLoop` | 每步刷新提示；合并内置工具与本会话 MCP 工具后再过滤模式；执行 MCP 工具前再次拦截 | 解析 `AGENTS.md`、拼 MCP JSON |
| `PermissionKind` | 封闭两种授权种类 | 界面文案 |

`RepoMapService` 和 `SessionMcpCatalog` 由 `RuntimeAssembler` 创建一次。CLI、TUI、Web 不得各自 `new` 一份，否则失效和缓存会对不上。

## 4. 系统提示刷新

### 4.1 组装入口

```java
public final class SystemPromptAssembler {
  public SystemPromptAssembler(RepoMapService repoMapService);
  public String assemble(Path executionCwd, String permissionSummary);
}
```

`SystemPromptAssembler` 是生产路径的唯一组装入口。`assemble` 先对执行工作区 `reload` 路径规则，再读取 `InstructionLoader.load` 的结果，插入仓库摘要，再拼上现有的记忆、技能、Bullet 和待办。组装器必须使用装配层交出的那一份 `RepoMapService`，不得在 `assemble` 时再 `new` 一份。

`InstructionLoader.systemPrompt(Path, String)` 保留给旧测试。它可以内部创建仅供该次调用使用的摘要服务，但生产路径不得再调用这个静态方法，否则会和循环里的共用摘要服务分成两份缓存。CLI、TUI、Web 的会话提示一律改为注入的组装器。`InstructionLoader` 自己不回调组装器。

CLI、TUI、Web 都走这一入口，不再各自拼提示。Web 删除 `"You are AgentCode, a careful coding assistant. Workspace: ..."`。权限摘要取自当前 `ToolContext.permissions().summary()`。Web 在每轮 `rebind` 之后再组装。

### 4.2 每步顺序

```mermaid
sequenceDiagram
  participant UI as Surfaces
  participant Agent as AgentLoop
  participant Rules as PathRuleService
  participant Asm as SystemPromptAssembler
  participant Map as RepoMapService
  participant Cat as SessionMcpCatalog
  participant Model as ModelAdapter

  UI->>Agent: runTurn messages
  Agent->>Rules: reload executionCwd
  Agent->>Asm: assemble prompt
  Asm->>Map: snapshot executionCwd
  Asm-->>Agent: full system prompt
  Agent->>Agent: write messages first slot
  Agent->>Agent: micro compact then full compact
  Agent->>Cat: toolsFor executionCwd
  Cat-->>Agent: session MCP tools
  Agent->>Model: next with visible tools
  Model-->>Agent: tool calls
  Agent->>Agent: execute tools
  alt source files changed
    Agent->>Map: invalidate executionCwd
  end
  Agent->>Rules: reload again
  Agent->>Asm: assemble again
```

约定：

1. 每一步都按这个顺序：`reload` 当前执行工作区路径规则，刷新系统提示，再微压缩，本轮第一步再按需完整压缩，再向 `SessionMcpCatalog.toolsFor` 取出本会话 MCP 工具并合成可见列表，最后调用模型。`AgentLoop` 使用 `toolContext.pathRuleService()`；若为空，则使用 `PathRuleService.defaultFor(toolContext.cwd())`。必须 `reload(toolContext.cwd())`，与 `InstructionLoader` 读取的是同一份按工作区缓存的服务。
2. `runTurn` 开始时刷新一次。调用方仍可在进入循环前写入初始系统提示，但循环内以 `AgentLoop` 刷新结果为准。
3. 指令文件每步都重新 `load`。用户或模型改了 `AGENTS.md` 后，后续模型请求使用新内容。
4. 刷新写回 `messages[0]`，这样会话保存的是本轮最后一次有效提示。模式约束仍不写回会话。
5. 若 `messages` 为空或第一条不是系统消息，先插入系统消息，再继续。
6. 摘要生成失败时，提示中省略仓库摘要，本轮继续。
7. 刷新必须发生在压缩之前，这样上下文占用按本步实际提示估算。

### 4.3 调用方注入

`AgentLoop` 新增：

```java
public void setPromptAssembler(SystemPromptAssembler assembler);
public void setRepoMapService(RepoMapService repoMapService);
public void setSessionMcpCatalog(SessionMcpCatalog catalog);
```

未注入组装器时，保持第二期行为：不改写已有系统提示。未注入 MCP 目录时，可见工具只有内置工具。未注入摘要服务时，不主动失效缓存。生产装配必须注入这三项，且摘要服务必须与组装器持有的是同一实例。旧测试若只关心循环，可以不注入。

`AssembledRuntime` 增加组装器、摘要服务和 MCP 目录后，三端入口必须继续往下传，不能只改装配记录：

| 端 | 必须改到的入口 | 执行工作区 |
| --- | --- | --- |
| CLI | `CliSession` 保留旧构造供测试；生产构造必须收下组装器，因为构造函数已经写入 `messages[0]`，此时循环尚未创建；`AgentCodeCli` 创建会话循环处再注入三项 | 绑定后的 `session.workspace` |
| TUI | `AgentCodeCli` 创建 `TuiApp` 时传入三项；`TuiApp` 保留旧构造供测试，生产构造必须收下这三项；`newAgentLoop` 再注入循环 | 当前 `cwd` |
| Web | `WebLauncher` 把三项放进 `AgentCodeWebServer.Workspace`；`Workspace` 保留旧构造供测试，生产工厂必须填这三项；`startTurn` 再注入循环 | 该会话 `executionCwd` |

`ToolContext.cwd()` 就是本轮执行工作区。Web 不得把服务器启动目录传给循环。工作区切换后，`WorkspaceFactory` 重新 `assemble`，`AgentCodeWebServer.bind` 必须同时替换组装器、摘要服务和 MCP 目录，不能只替换工具表和模型。

`TuiApp` 把这三项保存为字段。`configureExecutionWorkspace` 重建循环时，继续注入同一套组装器、摘要服务和目录，只更换执行工作区。

生产路径里所有写入初始 `messages[0]` 的地方，都改为调用注入的组装器，不再调用 `InstructionLoader.systemPrompt`：

- CLI：`CliSession` 构造、绑定 worktree、`/new`、`/resume`
- TUI：启动、新建、恢复、切换执行工作区
- Web：加载持久化会话、新建会话、分叉到独立 worktree

写入初始 `messages[0]` 之前，先对当前执行工作区执行 `PathRuleService.defaultFor(cwd).reload(cwd)`。`defaultFor` 首次创建时会 `reload`，但之后的快照会停在上一次结果；忽略文件在两轮之间被改坏或修好时，不重新 `reload` 就会用过期快照。

`CliCommands.execute` 保留现有签名供测试，并增加接收组装器和 `SessionMcpCatalog` 的重载。生产路径走新重载。凡按工作区读取项目文件或统计工具的命令，都使用 `session.workspace`，不再使用启动时的 `projectCwd`：`/new`、`/resume`、`/mcp`、`/tools`、`/status`、`/skills`、`/todo`、`/memory`、`/compact`。`/worktrees` 仍列出项目根登记的 worktree。`/tools` 和 `/status` 的工具列表、工具数包含当前会话 MCP 工具。`/mcp` 走 `catalog.statusFor(session.workspace)`，不再临时 `new McpService`。

旧构造或旧测试入口在组装器、摘要服务或 MCP 目录为空时，保持第二期行为：提示可回退到 `InstructionLoader.systemPrompt`，循环不刷新提示，可见工具不含动态 MCP 工具。生产装配不得走这条回退。

## 5. 指令文件

### 5.1 加载顺序

`InstructionLoader.load(Path cwd)` 改为：

1. `~/.claude/CLAUDE.md`
2. `~/.agentcode/CLAUDE.md`
3. 若路径规则快照有效：执行工作区根目录 `AGENTS.md`
4. 根目录 `CLAUDE.md`
5. 根目录 `CLAUDE.local.md`
6. 若路径规则快照有效：子目录 `AGENTS.md`，按相对路径从浅到深；同深度按路径名字典序

`InstructionLoader.load` 在 `cwd` 非空时自己先执行 `PathRuleService.defaultFor(cwd).reload(cwd)`，再根据快照决定是否加载项目内指令。`cwd` 为空时只返回用户级文件。不得依赖调用方记得先 `reload`：忽略文件可能在上次快照之后被改写。

子目录扫描遇到内置排除目录时整棵跳过，不进入 `.git`、`node_modules`、`target`、`.agentcode` 等目录。忽略命中路径和敏感文件也不加载。符号链接不跟随到工作区外。每个子目录文件的标签包含相对路径，例如 `project-agents:services/pay/AGENTS.md`。

忽略文件无法解析时，只返回第 1、2 步的用户级文件。

### 5.2 预算

1. `CLAUDE.md` 和 `CLAUDE.local.md` 全文保留。
2. 全部 `AGENTS.md` 合计不超过 4,000 token。估算走 `TokenEstimator.estimateText`。
3. 超出时从最浅、最早的 `AGENTS.md` 开始截断或整文件省略，优先保留更深路径的文件。
4. 发生截断时，在指令区末尾追加一行：`[AGENTS.md truncated to 4000 tokens]`。
5. 空文件和读失败文件跳过，不阻断本轮。

`TokenEstimator` 新增公共方法 `estimateText(String text)`，内部复用现有估算规则。不得在摘要或指令模块里另写一套计数。

## 6. 仓库结构摘要

### 6.1 接口

```java
public final class RepoMapService {
  public RepoMapSnapshot snapshot(Path executionCwd);
  public void invalidate(Path executionCwd);
}

public record RepoMapSnapshot(String text, boolean truncated, boolean failed) {
}
```

`text` 为空且 `failed=false` 表示没有可展示结构。`failed=true` 时调用方省略摘要，不把异常抛给本轮。

`WorkspaceServices.createDefault()` 和 `createDefault(Path)` 都创建 `RepoMapService`。无路径的测试装配也要能拿到同一类服务。`WorkspaceServices` 持有进程内共用的 `RepoMapService`。`SystemPromptAssembler` 和 `AgentLoop` 使用同一实例。缓存键是 `CanonicalPath.resolve(executionCwd)` 加上该工作区可扫描源文件的指纹。指纹按相对路径排序后，纳入每个文件的相对路径和内容摘要。每次 `snapshot` 都重新读取并计算内容摘要，不得先用修改时间和大小判断“没变”再跳过读文件：同一秒内改写且大小不变时，模型仍必须看到新签名。指纹未变且缓存未失效时，才复用上一份摘要。

### 6.2 扫描规则

1. `snapshot` 自己先对执行工作区 `reload` 路径规则。快照无效则返回失败关闭结果：不扫描。
2. 遍历工作区。遇到内置排除目录时整棵跳过；文件再按 `shouldSkip` 过滤。
3. 摘要只写相对路径，不写文件正文。
4. `.java` 文件提取 `package`、类型名和方法签名。方法签名保留可见性、返回类型、方法名和参数类型，不保留方法体。
5. 其他源码文件至少列出相对路径；能稳定识别时再补顶层类型或函数名。识别失败只保留路径。
6. 不引入新的解析依赖。扫描失败记 `failed=true`。

### 6.3 预算与截断

1. 摘要正文不超过 2,000 token。
2. 超出时先保留目录和公共类型，再省略方法细节。
3. 截断后追加 `[repo map truncated]`。
4. 提示中的摘要放在指令文件之后、技能列表之前，并注明这不是文件正文。

### 6.4 失效

下列情况必须让后续 `snapshot` 重建摘要：

1. 每次 `snapshot` 时，若源文件指纹与缓存不一致。这覆盖用户在编辑器中的修改、`git checkout`、同一轮内的外部改动，以及上一轮结束后才落盘的后台命令。
2. 本轮下列工具成功执行后，`AgentLoop` 立即 `invalidate(toolContext.cwd())`：
   - `write_file`、`edit_file`、`patch_file`、`modify_file`
   - `undo`、`undo_all`、`checkpoint_restore`
   - `run_command`、`background_tasks`

只读工具不主动失效。同一轮后续模型请求必须重新 `snapshot`。不能只依赖本进程工具写文件，否则编辑器里的改动对模型不可见。

## 7. 项目级 MCP

### 7.1 合并

`McpService` 使用构造时传入的执行工作区。`configuredServers()` 改为委托 `merge()`。合并步骤：

1. 读取用户 `~/.agentcode/mcp.json`，写入结果表。文件不存在时视为没有用户服务器。文件存在但无法解析时，不写入任何用户服务器，并把原因记入 `errors`。
2. 若当前执行工作区路径规则快照有效，直接读取工作区根目录 `.mcp.json`，同名覆盖。
3. 若路径规则快照有效，直接读取 `.agentcode/mcp.json`，同名再覆盖。
4. 路径规则快照无效时，停在第 1 步。

`.mcp.json` 和 `.agentcode/mcp.json` 由 `McpService` 直接读文件。不得对这两个路径调用 `PathRuleService.decide` 或 `shouldSkip`。`.agentcode` 虽是内置排除目录，只限制文件工具、搜索和摘要扫描，不阻止加载项目 MCP 配置。

某个项目文件解析失败时，跳过该文件，保留已经成功合并的服务器，并把错误记入 `McpMergeResult.errors()`。用户配置解析失败同样记入 `errors`，不阻断会话。Token 仍只从用户目录 `mcp-tokens.json` 读取。日志和状态文本不得输出 Token 原文。

```java
public McpMergeResult merge();
public record McpMergeResult(
    List<McpServerConfig> servers,
    List<McpServerStatus> statuses,
    List<String> errors) {}
public record McpServerStatus(String name, String source, boolean ok, String error) {}
```

`source` 取 `user`、`project-mcp`、`project-agentcode`。`errors` 记录配置文件级失败，包括用户 `mcp.json` 和项目文件无法解析。`statuses` 记录每个已合并服务器是否连上。`listTools()` 和 `createBackedTools()` 改为基于 `merge()`。单个服务器失败时，`statuses` 记录原因，其他服务器继续。

合并前对当前执行工作区执行 `PathRuleService.defaultFor(cwd).reload(cwd)`，避免用过期快照决定是否加载项目 MCP。

stdio 服务器启动时，进程工作目录必须是当前执行工作区，不能沿用 JVM 启动目录。合并结果里的每个 stdio 配置都带上该工作目录；协议回退和工具执行继续使用同一份配置。相对脚本路径按执行工作区解析。

单次 MCP 请求超时为 10 秒。超时必须覆盖阻塞读取，不能只在“当前没有可读字节”时检查。超时后结束该服务器进程，返回失败原因。进程已经退出或读到 EOF 时立即失败，不得把空行当成可跳过噪声继续空转。某个服务器失败只记入该服务器状态，不阻断其他服务器，也不让 `/mcp` 或 Web MCP 状态一直停住。

### 7.2 会话目录

```java
public final class SessionMcpCatalog {
  public List<ToolDefinition> toolsFor(Path executionCwd);
  public ToolDefinition find(Path executionCwd, String toolName);
  public List<McpServerConfig> serversFor(Path executionCwd);
  public McpMergeResult statusFor(Path executionCwd);
}
```

每次查询都用传入的执行工作区构造或复用对应的 `McpService`，不能沿用进程启动目录。`toolsFor`、`serversFor`、`find` 和 `statusFor` 共用同一缓存键和同一轮 `merge()` 结果。缓存键包含：规范化执行工作区、三个配置文件的内容摘要、忽略文件是否有效。键未变时复用上一轮的服务器、工具和状态，避免每轮重连全部服务器。键变化后重新 `merge()` 并 `createBackedTools()`。内容摘要避免只靠修改时间和大小，防止同一秒内改配置却复用旧工具。

`RuntimeAssembler` 先创建 `SessionMcpCatalog`，再 `DefaultTools.create(services, catalog)`，不再 `tools.addTools(mcpTools)`。共享 `ToolRegistry` 只含内置工具。`DefaultTools` 注释同步改掉“MCP 工具在该注册表创建之后再追加”。`DefaultTools.create(WorkspaceServices)` 保留给测试，辅助工具在未注入目录时仍临时创建 `McpService`。`AssembledRuntime` 增加 `SystemPromptAssembler`、`RepoMapService` 和 `SessionMcpCatalog`。

### 7.3 循环接线

`AgentLoop.visibleTools()`：

1. 取出内置 `tools.list()`。
2. 若已注入 `SessionMcpCatalog`，追加 `toolsFor(toolContext.cwd())`。
3. 再交给 `ToolAccessPolicy.visibleTools`。计划和只读继续隐藏 `mcp_` 动态工具，保留 `list_mcp_resources` 等只读辅助工具。

`AgentLoop` 执行工具时：

1. 若共享注册表中有该名称，交给 `ToolRegistry.execute`。内置工具继续走现有模式拦截。
2. 否则若本会话 MCP 目录中有该名称，先按当前模式调用 `ToolAccessPolicy.allows`。不允许则返回与注册表相同的拒绝文案，不执行服务器调用。
3. 允许后再运行该 MCP 工具。
4. 两处都没有，返回 `Unknown tool`。

不得把本会话 MCP 工具写回共享注册表。只过滤可见列表不够，执行入口必须再拦一次。拒绝文案复用 `ToolAccessPolicy.denialMessage`，动作描述与 `ToolRegistry` 相同：MCP 动态工具使用 `执行 <toolName>`。

生产路径的 `McpHelperTool` 注入同一份 `SessionMcpCatalog`，用 `serversFor(context.cwd())` 取当前执行工作区已合并的服务器，不再每次 `new McpService`。列出或读取资源、提示时仍按需连接对应服务器。合并规则变更后，计划模式读取的资源也来自当前执行工作区，并且和本轮动态工具看到的是同一套合并结果。

### 7.4 状态展示

| 端 | 入口 | 工作区 |
| --- | --- | --- |
| CLI | `/mcp` | `session.workspace`，不再用启动时的 `projectCwd` |
| TUI | `/mcp` | 当前执行 `cwd` |
| Web | `GET /api/sessions/{id}/mcp` | 该会话 `executionCwd` |

`/mcp` 和 Web 状态列出：合并后的服务器名、来源、是否可用、失败原因，以及配置文件级 `errors`。继续打印用户级配置，便于确认 `/mcp` 仍在管理用户目录。不在 Web 上编辑项目 MCP 文件。

Web `GET /api/sessions/{id}/mcp` 在会话不存在时返回 404。成功时 JSON 为：

```json
{
  "executionCwd": "<canonical path>",
  "servers": [
    {"name": "docs", "source": "project-agentcode", "ok": false, "error": "connection refused"}
  ],
  "errors": ["无法解析 .agentcode/mcp.json"]
}
```

`error` 在 `ok=true` 时为空字符串。响应不得包含 Token、环境变量原文或请求头原文。

Web 不新增右栏页签。`app.js` 在现有「运行概览」里、「本轮状态」之后增加「MCP 状态」卡片：选中会话后请求 `GET /api/sessions/{id}/mcp`，列出服务器名、来源、是否可用、失败原因，以及配置文件级 `errors`。切换会话或工作区后按新会话重读。没有服务器且没有错误时显示未配置。不在这张卡片上编辑项目 MCP 文件。

CLI `/tools`、`/status` 和 TUI 的 `/tools`、`toolCount()`、`/status` 改为：内置工具加当前会话 MCP 工具。列表同时展示这些动态工具。TUI 的 MCP 工具计数每次按当前 `cwd` 调用 `catalog.toolsFor(cwd).size()`，不得只在启动时计算一次。TUI `/mcp` 走 `catalog.statusFor(cwd)`，不再临时 `new McpService`。

## 8. 预算策略

本期不改这些已实现阈值，只把它们收成产品可核对的策略，并补上微压缩名单。

| 层 | 实现落点 | 阈值 |
| --- | --- | --- |
| 分页读取 | `ReadFileTool`、`WorkspaceFileAccess.DEFAULT_READ_LINES` | 未指定范围时最多 400 行 |
| 工具结果落盘 | `ToolResultStorage` | 单条 50,000 字符；一批 200,000 字符；预览 2,000 字符 |
| 微压缩 | `MicroCompactService` | 窗口 50%；保留最近 3 条 |
| 完整压缩 | `AgentLoop.compactIfNeeded` | 仅 `step == 0` 且等级为 `CRITICAL` 或 `BLOCKED`；保留最近 8 条 |

每一步先刷新提示，再微压缩，再在第一步按需完整压缩。完整压缩仍只发生在本轮第一步。

`MicroCompactService` 的可压缩名单改为：

- `read_file`
- `grep_files`
- `glob_files`
- `list_files`
- `run_command`
- `web_fetch`

删除无效的 `search_files`。

用户指定 `read_file.limit` 时，仍按指定行数返回，但结果继续受落盘阈值约束。

## 9. 权限种类

生产路径保持不变：

1. 改文件：`PermissionManager.checkWrite` 创建 `PermissionRequest`，种类为 `EDIT`。
2. 跑命令：`CommandApprovalPrompt` 做第二期合并确认，不改成 `PermissionRequest`。
3. 兼容路径：`PermissionPromptCommandApproval` 仍创建种类为 `COMMAND` 的 `PermissionRequest`。

### 9.1 `PermissionKind`

```java
public enum PermissionKind {
  EDIT("edit"),
  COMMAND("command");

  public String wireName();
  public static PermissionKind fromWireName(String raw);
}
```

`fromWireName` 去掉首尾空白后精确匹配。`null`、空白或无法识别时返回 `null`。大小写不折叠。

### 9.2 `PermissionRequest`

规范字段改为 `PermissionKind`。保留 `PermissionRequest(String kind, ...)` 旧构造；无法识别时抛出 `IllegalArgumentException`。`kind()` 返回枚举。Web JSON 写 `kind().wireName()`。前端继续比较 `'edit'` / `'command'`。

读取规则：

1. 是否展示“本轮允许编辑所有文件”，看 `kind == EDIT`。
2. Web `AutoPolicy.EDITS` 只对 `EDIT` 自动放行。
3. 无控制台时，`EDIT` 允许一次，`COMMAND` 拒绝一次。
4. 未知种类在构造阶段失败，不进入审批界面。

## 10. 失败策略

| 失败 | 谁发现 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- | --- |
| 忽略文件无法解析 | `PathRuleService.reload` | 用户消息保留，错误含无效行；项目指令、摘要和项目 MCP 都不加载 | 继续，但文件工具失败关闭 |
| 某个 `AGENTS.md` 读失败 | `InstructionLoader` | 跳过该文件 | 继续 |
| `AGENTS.md` 超出 4,000 token | `InstructionLoader` | 截断后的指令，并注明已截断 | 继续 |
| 仓库摘要扫描失败 | `RepoMapService` | 提示中没有结构地图 | 继续 |
| 摘要超出 2,000 token | `RepoMapService` | 截断后的摘要 | 继续 |
| 用户或项目 MCP 文件无法解析 | `McpService.merge` | 该文件不覆盖已合并结果；`errors` 给出原因 | 继续 |
| 某个 MCP 服务器失败 | `McpService` | 该服务器不可用，其他工具可用；`statuses` 列出原因 | 继续 |
| 计划或只读下调用 MCP 动态工具 | `AgentLoop` 执行入口 | 与第二期相同的模式拒绝文案 | 继续 |
| 完整压缩失败 | `CompactService` | 保留压缩前对话 | 继续 |
| 权限种类无法识别 | `PermissionRequest` 构造 | `IllegalArgumentException`，不弹审批 | 该次授权失败 |
| 未注入提示组装器或 MCP 目录 | `AgentLoop` | 不改写已有系统提示；可见工具不含动态 MCP 工具 | 继续，仅旧测试路径 |

## 11. 调用方影响

| 调用方 | 影响 | 处理 |
| --- | --- | --- |
| `InstructionLoader` | 加载顺序、路径规则和预算 | 按第 5 节改 `load`；生产提示不再走静态 `systemPrompt` |
| `SystemPromptAssembler` | 新增唯一组装入口 | 三端和循环都走它 |
| `WorkspaceServices` | 新增共用 `RepoMapService` | `createDefault()` 和 `createDefault(Path)` 都创建 |
| `RuntimeAssembler` | 不再注册 MCP 工具；交出组装器和目录 | 先建目录，再 `DefaultTools.create(services, catalog)`；`AssembledRuntime` 增加三个字段 |
| `DefaultTools` | 辅助工具自己 `new McpService` | 生产工厂把目录注入 `McpHelperTool` |
| `CliSession` / `AgentCodeCli` | 构造时就写初始提示；每轮提示、worktree 绑定、创建 TUI | 保留旧构造供测试；生产构造收下组装器；创建循环后注入三项；创建 `TuiApp` 时传入三项；斜杠命令改用 `session.workspace` |
| `TuiApp` | 系统提示、`/mcp`、`/tools`、工具计数、MCP 计数、切换 worktree | 生产构造收下三项并保存；`systemPrompt()` 和 `newAgentLoop` 都走这三项；`/tools`、工具计数、MCP 计数和 `/mcp` 都按当前 `cwd` 查目录 |
| `TuiCommands` | `/tools` 和 `/status` 只看共享注册表和启动时 MCP 计数 | 改为内置工具加当前会话 MCP 工具；MCP 计数即时查询 |
| `CliCommands` | `/new`、`/resume` 仍调用静态提示；多项命令仍用 `projectCwd`；`/tools` 只列共享注册表 | 保留旧 `execute` 供测试；生产重载接收组装器和目录；按工作区读取的命令改用 `session.workspace` |
| `WebLauncher` | 现在只把工具、模型、权限和检查点放进 `Workspace` | 同时放入组装器、摘要服务和 MCP 目录 |
| `AgentCodeWebServer` | 简化提示、共享工具表、无 MCP 状态、`Workspace` 字段不够、`bind` 不换新服务 | `Workspace` 增加三项，旧构造把新字段置空；`bind` 一并替换；生产路径的加载、新建、分叉和 `startTurn` 都走组装器；按会话执行工作区取 MCP；新增状态接口 |
| `AgentLoop` | 提示、压缩顺序、工具列表、工具执行、摘要失效 | 注入组装器、共用摘要服务和会话 MCP 目录 |
| `McpHelperTool` | 每次 `new McpService(context.cwd())` | 生产路径改走 `catalog.serversFor(context.cwd())` |
| `MicroCompactService` | 工具名单过期 | 换成真实工具名 |
| `AnthropicModelAdapter` | 两参 `next` 看不到会话 MCP 工具 | 生产循环只走三参 `next` |
| `PermissionManager`、`PermissionPromptCommandApproval`、`ConsolePermissionPrompt`、`CliPermissionPrompt`、`WebPermissionBroker`、`AgentCodeWebServer` | 比较或写出字符串种类 | 改为枚举；Web JSON 写 `wireName()`。TUI 按请求里的选项展示，不比较种类字符串 |
| `app.js` | 读 JSON `kind` | 不改种类协议；在运行概览增加 MCP 状态卡片 |
| 现有 `InstructionLoaderTest` | 断言四处 `CLAUDE.md` 顺序 | 保留；补 `AGENTS.md` 顺序和冲突 |

## 12. 实现顺序

按依赖从底向上，不要五项同时改入口。

| 步骤 | 内容 | 完成标志 |
| --- | --- | --- |
| 1 | P3-05：`PermissionKind`、请求模型、三端读取点和 Web JSON | 改文件仍为 `edit`；未知种类构造失败；命令确认界面不变 |
| 2 | P3-02：`AGENTS.md` 加载、预算、三端每轮刷新提示 | CLI / TUI / Web 都遵守根目录 `AGENTS.md`；`CLAUDE.md` 仍优先且不被截断 |
| 3 | P3-01：共用 `RepoMapService`、指纹失效和提示注入 | 能根据摘要定位公开类；编辑器或工具改签名后，后续请求看到新签名 |
| 4 | P3-03：MCP 合并、会话目录、辅助工具、执行期模式拦截、三端状态 | 同名时项目覆盖用户；辅助工具与动态工具使用同一套合并结果；用户或项目配置损坏时 `/mcp` 和运行概览能看到原因；计划和只读不能执行 `mcp_*`；Web 两个 worktree 会话工具互不串用 |
| 5 | P3-04：微压缩名单和预算回归 | `grep_files` / `glob_files` 的旧结果可被清理；400 / 50,000 / 50% / 80% 阈值保持可测 |

每步保持可运行。前一步的测试通过后再做下一步。第 2 步就可以接上提示刷新和路径规则 `reload`；第 3 步再把摘要插入组装器。

## 13. 测试方案

测试走公共接口，使用临时目录和真实文件。

| 编号 | 行为 | 入口 |
| --- | --- | --- |
| T1 | `edit` / `command` 可解析；未知值返回 `null`；旧构造 `"unknown"` 抛错 | `PermissionKind`、`PermissionRequest` |
| T2 | 改文件请求种类为 `EDIT`；Web JSON `kind` 仍为 `edit` | `PermissionManager`、`AgentCodeWebServer` |
| T3 | 加载顺序为用户 `CLAUDE.md`、应用 `CLAUDE.md`、根 `AGENTS.md`、根 `CLAUDE.md`、`CLAUDE.local.md`、子目录 `AGENTS.md` | `InstructionLoader` |
| T4 | 同目录 `CLAUDE.md` 与 `AGENTS.md` 冲突时，提示中后者覆盖关系仍以后加载的 `CLAUDE.md` 为准 | `InstructionLoader` |
| T5 | 只有超长 `CLAUDE.md` 时，提示仍包含全文 | `InstructionLoader` |
| T6 | `AGENTS.md` 合计超过 4,000 token 时截断，并保留更深路径文件 | `InstructionLoader` |
| T7 | 忽略文件损坏时，即使调用前没有手工 `reload`，提示也不含项目 `AGENTS.md` / `CLAUDE.md` | `SystemPromptAssembler`、`InstructionLoader` |
| T8 | Web 系统提示包含项目 `CLAUDE.md` 或 `AGENTS.md`，不再是简化句 | `AgentCodeWebServer` |
| T9 | 同一轮改写 `AGENTS.md` 后，下一次模型请求使用新内容 | `AgentLoop` + 假模型 |
| T10 | Java 摘要含包名、类型名和方法签名，不含方法体；`.env` 不出现 | `RepoMapService` |
| T11 | 不经过 AgentCode 工具、直接改源文件方法签名后，下一次 `snapshot` 含新签名；改写后文件大小保持不变时同样成立 | `RepoMapService` |
| T12 | 摘要生成失败时 `assemble` 仍返回可用提示 | `SystemPromptAssembler` |
| T13 | 用户与 `.agentcode/mcp.json` 同名时，合并结果使用项目配置 | `McpService` |
| T14 | 仅有 `.mcp.json` 的项目仍能合并出该服务器 | `McpService` |
| T15 | 忽略文件损坏时，`merge` 只有用户服务器 | `McpService` |
| T15b | 用户 `mcp.json` 无法解析时，`merge` 不写入用户服务器，`errors` 含原因 | `McpService` |
| T16 | 工作区存在 `.agentcode/mcp.json` 时，即使 `.agentcode` 被内置排除，仍能合并出该服务器 | `McpService` |
| T17 | 一个服务器失败时，`createBackedTools` 仍返回其他服务器工具，状态含失败原因 | `McpService` |
| T17b | 服务器只输出非 MCP 文本后保持存活，或按 `newline-json` 读到 EOF 时，探测在超时内失败，不无限等待 | `McpClient` |
| T17c | 配置使用相对脚本路径，且 JVM 启动目录不是执行工作区时，仍能按执行工作区启动该服务器 | `McpService` |
| T18 | 两个不同执行工作区的 `SessionMcpCatalog.toolsFor` 返回各自项目工具 | `SessionMcpCatalog` |
| T19 | 计划模式可见工具不含 `mcp_` 动态工具，仍含 `read_mcp_resource`；直接执行 `mcp_*` 也被拒绝 | `AgentLoop` |
| T19b | 注入目录后，`list_mcp_resources` 使用 `serversFor` 的合并结果，不再单独读启动目录配置 | `McpHelperTool`、`SessionMcpCatalog` |
| T20 | CLI `/mcp` 在绑定 worktree 后列出该 worktree 的服务器和失败原因 | `CliCommands` |
| T21 | Web `GET /api/sessions/{id}/mcp` 按该会话执行工作区返回第 7.4 节 JSON；未知会话返回 404；响应不含 Token | `AgentCodeWebServer` |
| T21b | 运行概览展示当前会话 MCP 服务器和失败原因 | `app.js` 手工验收，接口仍以 T21 为准 |
| T22 | 微压缩清理 `grep_files` 和 `glob_files` 的旧结果，保留最近 3 条 | `MicroCompactService` |
| T23 | 不带范围读取超过 400 行的文件时分页；单条超长结果落盘并回预览 | `read_file`、`ToolResultStorage` |
| T24 | 生产循环把含 MCP 工具的可见列表传给三参 `next` | `AgentLoop` + 记录工具列表的测试适配器 |
| T25 | 全量 `mvn test` | Maven |

界面手工验收沿用产品设计第 7 节的 15 步场景。CLI 至少走通：加载根目录 `AGENTS.md`、分页读取超长文件、改文件审批和命令确认界面不错位。Web 至少走通：同一条 `AGENTS.md` 约定生效，并能看到 MCP 失败原因。

## 14. 风险与对策

| 风险 | 影响 | 对策 |
| --- | --- | --- |
| 只在会话开始刷新提示 | 中途改 `AGENTS.md` 或源文件后，模型继续用旧地图 | 每步重新加载指令；摘要按指纹或工具失效重建 |
| 只在本进程写文件后失效摘要 | 编辑器修改对模型不可见 | 每次 `snapshot` 用源文件内容指纹判断是否重建 |
| 摘要指纹只看修改时间和大小 | 同一秒内改签名且大小不变时，模型继续用旧摘要 | 每次 `snapshot` 都计算文件内容摘要，不用修改时间和大小跳过读文件 |
| 组装器和循环各持一份摘要服务 | `invalidate` 打不到下一轮 `snapshot` | `WorkspaceServices` 持有共用实例 |
| MCP 工具留在共享注册表 | Web 两个 worktree 会话互相看到对方的项目工具 | 动态工具只放在 `SessionMcpCatalog` |
| MCP 执行不走模式拦截 | 计划或只读下仍可能调用项目外部工具 | 执行前再次 `ToolAccessPolicy.allows` |
| MCP 读取超时盖不住阻塞 `read` | 非 MCP 输出或进程退出后，`/mcp` 和 Web 状态一直停住 | 超时覆盖整次读取；EOF 立即失败；超时后结束进程 |
| MCP 进程沿用 JVM 启动目录 | 相对脚本在会话工作区里找不到，随后探测失败或卡住 | stdio 进程工作目录设为当前执行工作区 |
| 用 `shouldSkip` 判断 `.agentcode/mcp.json` | 项目 MCP 正式入口永远加载失败 | 配置文件由 `McpService` 直接读取 |
| `ToolRegistry.addTools` 使用 `putIfAbsent` | 即使重注册，同名旧工具也不会被替换 | 本期不再把 MCP 工具放进共享注册表 |
| Web 继续使用简化提示 | Web 验收 `AGENTS.md` 失败 | 三端共用 `SystemPromptAssembler` |
| 三端漏注入组装器或目录 | 某一端主路径看不到指令、摘要或项目 MCP | `TuiApp`、`WebLauncher`、`Workspace` 和三处循环创建都必须传到 |
| 生产继续调用静态 `systemPrompt` | 摘要缓存和循环失效不是同一份服务 | 生产只走注入的组装器，包括会话开始时写入的初始提示 |
| Web `bind` 只替换工具和模型 | 切换工作区后仍用旧组装器和旧 MCP 目录 | `bind` 同时替换三项新服务 |
| TUI 切换 worktree 后重建循环却不重新注入 | 新循环退回第二期提示，也看不到项目 MCP | `TuiApp` 保存三项，`newAgentLoop` 每次都注入 |
| 先压缩再刷新提示 | 占用估算不含本步新摘要和指令 | 每步先刷新，再压缩 |
| 预算截断 `CLAUDE.md` | 现有项目约定丢失 | 预算只作用于 `AGENTS.md` |
| 摘要扫描敏感文件 | 密钥进入提示 | 扫描走路径规则，排除目录整棵跳过 |
| CLI 斜杠命令继续使用 `projectCwd` | 绑定 worktree 后提示、技能、待办、压缩落盘、状态和实际工具不一致 | 按工作区读取的命令改为 `session.workspace` |
| `/tools` 仍只列共享注册表 | 用户以为项目 MCP 工具没有加载 | 列表加上当前会话 MCP 工具 |
| 写入初始提示前不 `reload` 路径规则 | 忽略文件已损坏时，会话开头仍注入项目指令 | 先 `reload`，再组装初始 `messages[0]` |
| `InstructionLoader.load` 或摘要扫描依赖调用方先 `reload` | 忽略文件在上次快照之后被改写时，项目指令、摘要或 MCP 仍按旧规则处理 | `load`、`assemble` 和 `snapshot` 自己先 `reload` |
| `CliSession` 构造时还没有组装器 | 启动时仍走静态提示，或根本写不出第三期提示 | 生产构造收下组装器；旧构造留给测试 |
| TUI 启动时计算一次 MCP 计数 | 切换 worktree 后 `/status` 仍显示旧工作区数量 | 每次按当前 `cwd` 调用 `toolsFor` 计数 |
| 每轮重连全部 MCP 服务器 | 每条用户消息都变慢 | 配置内容和工作区未变时复用缓存 |
| 辅助工具另起一份 `McpService` | 计划模式读到的服务器和本轮动态工具不是同一套合并结果 | 生产路径走 `catalog.serversFor` |
| 用户 MCP 配置损坏却被静默忽略 | `/mcp` 和 Web 看不到原因 | 解析失败写入 `errors` |
| 忽略文件损坏后仍合并项目 MCP | 文件工具已关闭，项目外部工具仍可用 | `merge` 先看路径规则快照 |
| 把生产命令确认改回 `PermissionRequest` | 命令界面退回第二期之前 | 生产路径只收口 `EDIT` 创建点和兼容 `COMMAND` 路径 |
| `ToolContext.withXxx` 漏拷字段 | 同一轮后半段丢失路径规则或模式 | 与第一期相同，所有副本方法同步改 |
| 微压缩继续写 `search_files` | 搜索结果不会被清理 | 改为 `grep_files` 和 `glob_files` |
| 生产走两参 `next` | 模型看不到本会话 MCP 工具 | 循环只调用三参方法 |

## 15. 验收标准

第三期完成需同时满足：

1. 产品设计第 7 节 15 步场景可手工走通。
2. 第 13 节自动化测试通过，全量 `mvn test` 成功。
3. CLI、TUI、Web 使用同一套提示组装和 MCP 合并规则。
4. 现有只含 `CLAUDE.md`、只含用户 MCP 或只含 `.mcp.json` 的用法不被破坏。
5. 审批文案、按钮和 Web JSON 种类取值与第二期一致。

本文已确认，可以按第 12 节顺序改 `src`。

## 16. 参考

- [设计规范](design-standards.md)
- [第三期产品设计方案](phase3-design.md)
- [第二期技术设计方案](phase2-technical-design.md)
- [权限种类技术设计方案](permission-kind-technical-design.md)
- `src/main/java/com/agentcode/instructions/InstructionLoader.java`
- `src/main/java/com/agentcode/mcp/McpService.java`
- `src/main/java/com/agentcode/cli/RuntimeAssembler.java`
- `src/main/java/com/agentcode/core/AgentLoop.java`
- `src/main/java/com/agentcode/web/AgentCodeWebServer.java`
- `src/main/java/com/agentcode/permissions/PermissionRequest.java`

## 17. 维护记录

- 2026-12-25：建立草案 0.1。按已确认的第三期产品设计 0.5，补齐提示刷新、`AGENTS.md`、仓库摘要、会话级 MCP、预算收口和权限种类。
- 2026-12-25：按架构评审修订 0.2。补上 MCP 执行期模式拦截、`.agentcode/mcp.json` 直接读取、共用摘要服务、源文件指纹失效、三端注入点、每步先刷新再压缩，以及 `/tools` 与 `/mcp` 的调用方影响。
- 2026-12-25：复评后修订 0.3。补上 `TuiApp`、`WebLauncher` 和 `Workspace` 的传递；生产提示不再走静态 `systemPrompt`；循环同时注入共用摘要服务；每次 `snapshot` 都比较源文件指纹。
- 2026-12-25：再评后修订 0.4。补上 Web `bind`、TUI 切换 worktree 后重建循环，以及三端所有初始系统提示写入点。
- 2026-12-25：再评后修订 0.5。CLI 斜杠命令改按 `session.workspace` 组装提示和统计工具，循环调用方同时注入摘要服务。
- 2026-12-25：再评后修订 0.6。摘要指纹改为内容摘要；初始提示先重载路径规则；CLI / TUI 的 `/tools`、`/mcp`、`/status` 和其余按工作区读取的命令对齐当前执行工作区。
- 2026-12-25：再评后修订 0.7。指令加载、提示组装和摘要扫描自行重载路径规则；`CliSession` 构造时收下组装器；补上 Web MCP 状态 JSON。
- 2026-12-25：再评后修订 0.8。纠正 `defaultFor` 首次快照的事实描述；补上 `CliSession` 旧构造、空 `cwd` 加载，以及权限种类的全部读取点。
- 2026-12-25：再评后修订 0.9。旧测试入口在未注入新服务时保持第二期行为；MCP 模式拒绝文案与注册表对齐。
- 2026-12-25：把可后补项收进 0.10。辅助工具改走会话目录；用户 MCP 解析失败写入 `errors`；时序图补上 `toolsFor`；Web 在运行概览展示 MCP 状态；无路径装配也创建摘要服务。摘要指纹继续每次计算内容摘要。
- 2026-12-25：复评后修订 0.11。每步顺序写明先取会话 MCP 工具；目录四个查询共用同一缓存；P3-03 完成标志补上辅助工具和配置错误可见。
- 2026-12-25：复评后修订 0.12。TUI 的 MCP 工具计数改为 `toolsFor` 的工具数，状态展示仍走 `statusFor`。
- 2026-12-25：修订 0.13。第 4.2 节时序图不再使用 Mermaid 保留字 `Loop` 作为参与者名，图可以正常渲染。
- 2026-12-25：技术设计 0.13 确认为正式稿。开始实施顺序第 1 步：权限种类。
- 2026-12-25：验收后修订 0.14。MCP 探测超时覆盖阻塞读取，进程退出立即失败；stdio 进程工作目录改为当前执行工作区。
- 2026-12-25：完成实施顺序第 1 步。权限种类收成枚举，Web JSON 仍输出 `edit` / `command`。开始第 2 步。
- 2026-12-25：完成实施顺序第 2 步。加载 `AGENTS.md`，三端每步刷新提示。开始第 3 步。
- 2026-12-25：完成实施顺序第 3 步。仓库摘要按内容指纹复用和失效。开始第 4 步。
- 2026-12-25：完成实施顺序第 4 步。MCP 按会话执行工作区合并，动态工具不进共享注册表。开始第 5 步。
- 2026-12-25：完成实施顺序第 5 步。微压缩名单补上 `grep_files` / `glob_files`，预算阈值回归通过。枚举与协议边界条款已写入设计规范。
