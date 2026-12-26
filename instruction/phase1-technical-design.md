# AgentCode 第一期技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 已确认，按当前代码接线开发 |
| 版本 | 0.9 |
| 日期 | 2026-12-24 |
| 对应产品设计 | [phase1-design.md](phase1-design.md) |
| 对应计划条目 | P1-01 ～ P1-05 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web |
| 读者 | 实现、评审、测试 |

本文把第一期产品设计落成可实现的技术方案。产品规则以 `phase1-design.md` 为准；本文补充模块边界、接口、时序、数据链路、存储和验收。实现必须复用 [设计规范](design-standards.md) 中的模式和约束。

## 1. 背景与目标

AgentCode 已具备 Agent 循环、工具注册、权限审批、会话持久化和 Git 检查点实现。第一期不新增运行时进程，只把已有闭环接完整，使一次任务具备可对标 CLI Agent 的基本路径：打点、检索、审查、取消、回退。

技术目标：

1. 三端创建 `AgentLoop` 时注入 `GitCheckpointService`，每轮开始前打检查点。
2. CLI、TUI、Web 都能取消当前轮，并把 `(Interrupted)` 写入会话。
3. 强化 `read_file`、`grep_files`，新增 `glob_files`。
4. 新增只读工具 `git_status`、`git_diff`、`git_log`。
5. 写文件在落盘前经过路径权限和 Diff 确认。

非目标：多模型适配、计划模式、权限模式切换、忽略文件、命令沙箱、强杀正在运行的命令、repo map、无头模式。

## 2. 设计约束

1. 复用现有分层：`core`、`tool`、`tools`、`command`、`fs`、`permissions`、`git`、`session`、`undo`。
2. 核心规则放在运行时；三端只负责采集输入和展示结果。
3. 新增依赖从外部传入，不在工具内部 `new` 服务对象。
4. 检查点失败不阻断本轮；取消必须落盘；读取失败返回明确错误。
5. 旧工具参数保持兼容。
6. 不引入 JGit、新 HTTP 框架或新前端工程。
7. 测试通过公共接口验证行为。
8. 新增类型、方法、字段、工具参数必须见名知义，并遵守本文第 2.1 节命名约定。

### 2.1 命名约定

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 类名 | 名词，表达职责 | `GitQueryService`、`GitStatusTool`、`FileReviewPrompt` |
| 方法名 | 动词开头 | `isGitRepository`、`createCheckpoint`、`reviewAndWrite` |
| 布尔方法 | `is` / `can` / `has` 开头 | `isGitRepository`、`canWrite` |
| 工具名 | 已有风格：小写加下划线 | `git_status`、`glob_files` |
| 新增工具参数 | camelCase，与 `edit_file` 的 `oldText` 一致 | `maxResults`、`startLine` |
| 兼容别名 | 仅在读取时接受旧写法或蛇形写法 | 读 `max_results` 时映射到 `maxResults` |
| 禁止 | 含糊缩写、保留字、单字母业务名 | 不用 `Loop`、`Ctx`、`Svc`、`n` 作为类型或字段名 |

分页参数不用 `offset`。`offset` 容易被理解成字符偏移。统一使用 `startLine`，含义是从 1 开始的起始行号。

### 2.2 本次评审已修正的问题

1. `read_file` 增加行号后，TUI `/patch` 若继续把工具输出当原文，会把行号写回文件。快捷命令必须直接读磁盘原文。
2. 默认拒绝 Diff 会让现有 `edit_file` / `patch_file` 测试失败。测试必须显式注入“全部接受”的审查实现。
3. `GitQueryService` 和 `GitCheckpointService` 必须一并注入 `DefaultTools`，不能只注入检查点服务。
4. TUI 当前 `agentFuture.cancel(true)` 会打断工作线程，与“当前工具允许跑完”冲突。第一期只设置取消标志，不再强制中断线程。
5. `WorkspaceFiles`、`isRepo`、`Conversation.loop`、`offset` 这些名字不够明确，已改名。

### 2.3 0.3 评审补充

上一稿仍有调用方和封装问题，本节之后的设计已按下面结论修正：

1. `ToolContext` 是 record。新增字段后，`withTurnId` / `withToolCallId` 如果漏拷审查提示，生产写文件会在运行中突然被拒绝。
2. 检查点要同时接到 `AgentLoop` 和 `CheckpointTool`。只改一处，列表和自动打点会对不上调用预期。
3. `DefaultTools.create()`、`TuiApp`、`AgentCodeWebServer`、`AgentLoop` 的现有构造器必须保留，否则测试和启动入口会一起断。
4. `undo`、`checkpoint_restore` 也会写文件，但不走 `FileReviewService`。第一期要明确它们不进入 Diff 确认，避免实现时漏改或误改。
5. 新增封装必须失败可继续：检查点失败不阻断本轮，Git 查询失败返回工具错误或说明，审查提示异常视为拒绝且不落盘。

## 3. 现状与差距

| 能力 | 现状 | 第一期技术动作 |
| --- | --- | --- |
| 检查点 | P1-01 已接通：`RuntimeAssembler` 创建 `WorkspaceServices`，CLI / TUI / Web 把同一检查点服务挂到 `AgentLoop` | 保持失败不阻断本轮；新界面继续注入同一服务 |
| 取消 | P1-02 已接通：CLI 工作线程 + `SIGINT`，Web 保存 loop 引用并提供 cancel API，TUI 取消后不再补写第二条 `(Interrupted)` | 保持协作式取消；新界面继续只调用 `loop.cancel()` |
| 读取 | P1-03 已接通：`read_file` 输出 `行号|文本`，默认最多 400 行 | 保持 `startLine` / `limit`，TUI `/patch` 继续读磁盘原文 |
| 搜索 | P1-03 已接通：`grep_files` 支持 regex / glob / maxResults，并新增 `glob_files` | 路径解析继续走 `WorkspaceFileAccess` |
| Git 查询 | P1-05 已接通：`GitQueryService` 提供只读状态、Diff 和日志；Web 面板仍走 `GitWorktreeService` | 保持只读，不与 Web 写操作合并 |
| 写入 | P1-04 已接通：先 `canWrite`，再审查 Diff，落盘前复核后再写入 | 无交互默认拒绝；写路径走 `WorkspaceFileAccess`；TUI 快捷命令在工作线程等待审查 |

当前写入链路：

```text
Write/Edit/Patch/Modify Tool
  -> 计算 after
  -> PermissionManager.canWrite
  -> FileReviewService.reviewAndWrite
  -> Files.writeString
  -> UndoStore.save
  -> 把 Diff 作为工具结果返回给模型
```

目标写入链路：

```text
Write/Edit/Patch/Modify Tool
  -> 计算 after
  -> PermissionManager.canWrite
  -> FileReviewService.reviewAndWrite
  -> FileReviewPrompt.review(diff)
  -> 接受后才 Files.writeString 和 UndoStore.save
```

## 4. 总体架构

```mermaid
flowchart TB
  subgraph surfaces [交互层]
    CLI[AgentCodeCli]
    TUI[TuiApp]
    WEB[AgentCodeWebServer]
  end

  subgraph runtime [运行时]
    AGENT[AgentLoop]
    REG[ToolRegistry]
    CTX[ToolContext]
  end

  subgraph services [领域服务]
    CKPT[GitCheckpointService]
    GITQ[GitQueryService]
    PERM[PermissionManager]
    REVIEW[FileReviewService]
    UNDO[UndoStore]
    SESS[SessionStore]
  end

  CLI --> AGENT
  TUI --> AGENT
  WEB --> AGENT
  AGENT --> CKPT
  AGENT --> REG
  REG --> CTX
  CTX --> PERM
  CTX --> REVIEW
  REVIEW --> UNDO
  REG --> GITQ
  CLI --> SESS
  TUI --> SESS
  WEB --> SESS
```

职责划分：

| 模块 | 对外职责 | 不负责 |
| --- | --- | --- |
| `AgentLoop` | 一轮内的模型/工具循环、取消检查、触发检查点 | 渲染、会话文件格式 |
| `GitCheckpointService` | 用临时 index 打点、列出、恢复 | 决定何时打点 |
| `GitQueryService` | 只读 status / diff / log | 暂存、提交、推送 |
| `FileReviewService` | 生成 Diff、询问确认、写文件、记 undo | 具体 UI |
| `FileReviewPrompt` | 向用户展示 Diff 并返回决定 | 写磁盘 |
| `PermissionManager` | 路径和命令授权 | 判断某次 Diff 是否可接受 |
| 三端入口 | 创建 loop、注入依赖、取消、保存会话 | 工具内部算法 |

## 5. 模块设计

### 5.1 P1-01 检查点接线

`AgentLoop` 保持现有打点逻辑，不改算法：

- 进入 `runTurn` 后、第一步模型调用前执行。
- `checkpointService == null` 时跳过。
- 失败只打日志。

生产装配已经收到 `RuntimeAssembler`。`AgentCodeCli` 只负责启动分流。P1-01 的 `WorkspaceServices` 由装配层创建，再交给三端。

三端注入规则：

| 入口 | 注入点 | cwd |
| --- | --- | --- |
| CLI | `CliSession` 创建 `AgentLoop` 之后立刻 `setCheckpointService` | `CliSession.bindWorkspaceIfNeeded()` 得到的目录 |
| TUI | `configureExecutionWorkspace` 和 `switchModel` 重建 loop 之后 | 当前执行目录，路径先经 `CanonicalPath` / `SessionWorkspace` |
| Web | `startTurn` 内创建 loop 之后 | `Conversation.executionCwd` |

`CheckpointTool` 改为构造注入 `GitCheckpointService`，禁止在 `run` 内 `new GitCheckpointService()`。

新增装配对象 `WorkspaceServices`。P1-01 先收检查点服务；P1-05 再把 `GitQueryService` 加进同一工厂：

```java
public final class WorkspaceServices {
  public static WorkspaceServices createDefault();
  public GitCheckpointService checkpointService();
}
```

`DefaultTools` 保留现有无参入口，并增加注入重载：

```java
public static ToolRegistry create();
public static ToolRegistry create(WorkspaceServices services);
```

`create()` 内部调用 `create(WorkspaceServices.createDefault())`，现有测试和旧调用方不用改签名。生产启动改为：

```java
WorkspaceServices services = WorkspaceServices.createDefault();
ToolRegistry tools = DefaultTools.create(services);
tools.addTools(mcpTools);
agentLoop.setCheckpointService(services.checkpointService());
```

`RuntimeAssembler.assemble` 负责创建 `WorkspaceServices` 和工具注册表。CLI、TUI、Web 从装配结果取出同一个 `checkpointService`。TUI 切换模型或切换会话工作区时，必须把该服务重新挂到新的 `AgentLoop` 上。

`GitCheckpointService` 与 `GitQueryService` 都不在 Java 对象里保存仓库状态，状态在 Git 引用和工作区文件中。因此即使调用方创建了多个服务实例，只要 `cwd` 相同，列出的检查点仍然一致。生产路径仍应复用同一个 `WorkspaceServices`，避免重复装配。

检查点算法保持不变：

1. 复制当前 index 到临时文件。
2. 设置 `GIT_INDEX_FILE` 后执行 `git add -A`、`git write-tree`。
3. 以 `refs/agentcode/checkpoints` 为父提交，执行 `git commit-tree`。
4. `git update-ref refs/agentcode/checkpoints <commit>`。
5. 删除临时 index。

用户真实 index、工作区和当前分支不被修改。

### 5.2 P1-02 取消

`AgentLoop` 继续使用 `volatile boolean cancelled`。`cancel()` 只置位，不抛异常。新一轮开始前由调用方执行 `resetCancellation()`；`runTurn` 不再自行清除该标记，避免提交后立刻取消被抹掉。

取消检查时机：

- 每步开始前
- 模型返回后、执行工具前
- 每个工具开始前

第一期不中断已经发出的模型 HTTP 请求，也不强杀正在运行的 `run_command`。当前步骤结束后，循环看到标志并追加 `(Interrupted)`。

CLI：

- `runTurn` 放到工作线程。
- 本轮执行期间注册 `SIGINT`：调用 `loop.cancel()`，界面提示正在停止。
- 等待 `> ` 输入时，Ctrl+C 仍按现有逻辑退出。
- 工作线程结束后保存会话，再回到输入循环。

TUI：

- `cancelAgent()` 只调用 `loop.cancel()`，不调用 `agentFuture.cancel(true)`。
- 当前工具允许跑完；循环在下一处检查点看到取消标志后结束。
- `(Interrupted)` 以 `AgentLoop` 返回结果为准，TUI 不再向会话补写第二条。
- 取消时若正在等待权限确认，视为拒绝该确认。
- 取消后必须 `sessions.save`。

Web：

- `Conversation` 增加 `volatile AgentLoop runningAgentLoop`。
- `startTurn` 创建 loop 后写入该字段，结束时清空。
- 新增 `POST /api/sessions/{id}/cancel`。
- 若当前正在等待权限或 Diff 确认，取消同时完成对应 future，结果视为拒绝。
- 通过 SSE 发送 `turn_cancelled`，payload 含 `sessionId`。
- 前端在 `running=true` 时把发送按钮换成停止按钮。

### 5.3 P1-03 读取与搜索

新增内部辅助模块 `WorkspaceFileAccess`，供 `read_file`、`grep_files`、`glob_files` 共用：

- 解析相对路径并限制在 `cwd` 内
- 检查 `canRead`
- 判断排除目录
- 按 glob 匹配文件名

`read_file` 输出约定：

```text
1|package com.agentcode.core;
2|
3|public class AgentLoop {
...
[truncated: showing lines 1-400 of 812. Call read_file with startLine=401]
```

分页规则：

- 未传 `startLine` / `limit` 且总行数 ≤ 400：返回全部行，带行号。
- 未传分页且总行数 > 400：返回 1～400 行，并给出下一 `startLine`。
- 显式传入时按参数返回；`startLine < 1` 或 `limit < 1` 返回错误。
- 读取时同时接受旧名 `offset`，语义等同 `startLine`。
- 文件大于 10 MB 仍拒绝。

为兼容旧测试，小文件仍返回完整内容，只是增加行号前缀。若现有测试断言不含行号，实现时同步改测试，不保留两套输出格式。

TUI `/read` 可以继续调用 `read_file`。TUI `/patch` 不得使用带行号的 `read_file` 输出，必须通过 `WorkspaceFileAccess` 读取磁盘原文后再替换。

`grep_files`：

- `regex=false` 时 `line.contains(pattern)`。
- `regex=true` 时编译 `Pattern`；失败返回 `invalid regex`。
- `glob` 使用 `FileSystem.getPathMatcher("glob:" + glob)`，匹配相对搜索根的路径。
- 命中格式保持 `相对路径:行号: 文本`。
- 单行超过 240 字符截断并加 `...`。
- 达到 `maxResults` 后停止，末尾追加 `[truncated: maxResults=N]`。读取时接受 `max_results` 别名。

`glob_files`：

- 从 `path` 起 walk，深度上限 20。
- 跳过现有排除目录。
- 返回相对路径，目录以 `/` 结尾。
- 默认最多 200 条，参数名为 `maxResults`。

### 5.4 P1-05 Git 只读查询

新增 `com.agentcode.git.GitQueryService`，接口保持小：

```java
public final class GitQueryService {
  public boolean isGitRepository(Path workspaceRoot);
  public GitStatusSnapshot readStatus(Path workspaceRoot);
  public String readDiff(Path workspaceRoot, String relativePath, boolean staged);
  public List<GitCommitSummary> readRecentCommits(Path workspaceRoot, int maxCount);
}
```

配套类型：

- `GitStatusSnapshot`：分支名、是否 detached、变更文件列表
- `GitChangedFile`：相对路径、状态
- `GitCommitSummary`：短 hash、作者、时间、标题

工具类名：`GitStatusTool`、`GitDiffTool`、`GitLogTool`、`GlobFilesTool`。

实现继续调用 git CLI，设置超时，不修改仓库。`GitWorktreeService` 继续服务 Web 面板，第一期不合并两套服务。Git 进程执行已经收到 `GitProcessRunner`，`GitQueryService` 必须复用它，不再另写一套超时和读流逻辑。路径比较继续走 `CanonicalPath`。

工具映射：

| 工具 | 调用 | 截断 |
| --- | --- | --- |
| `git_status` | `readStatus` | 变更文件超过 200 个时截断 |
| `git_diff` | `readDiff` | 超过 400 行截断 |
| `git_log` | `readRecentCommits` | `maxCount` 默认 20，上限 50 |

非仓库时工具返回成功说明，而不是抛错：`Not a git repository.` 这样模型可以改用其他工具，而不会把整轮打成失败。

### 5.5 P1-04 Diff 确认

新增：

```java
public interface FileReviewPrompt {
  FileReviewDecision review(FileReviewRequest request);
}

public record FileReviewRequest(Path file, String verb, String diff) {}

public record FileReviewDecision(boolean accepted, String feedback) {
  public static FileReviewDecision accept() { ... }
  public static FileReviewDecision reject(String feedback) { ... }
}
```

`ToolContext` 增加 `FileReviewPrompt fileReviewPrompt`。现有二参、三参构造器保留，默认使用 `RejectingFileReviewPrompt`，即无交互则拒绝。新增：

```java
public ToolContext withFileReviewPrompt(FileReviewPrompt fileReviewPrompt);
```

`withToolCallId` / `withTurnId` 必须复制原 `fileReviewPrompt`。`AgentLoop` 每次执行工具前都会调用这两个方法；漏拷会导致同一轮里前一次能审查、后一次被默认拒绝。

测试写文件时必须显式传入 `AcceptingFileReviewPrompt`。生产三端必须传入各自的交互实现：`ConsoleFileReviewPrompt`、`TuiFileReviewPrompt`、`WebFileReviewPrompt`。

`FileReviewService.reviewAndWrite` 顺序固定为：

1. 内容相同则直接返回。
2. `canWrite`，失败则返回权限错误，不进入 Diff 确认。
3. 生成 unified diff。
4. `fileReviewPrompt.review(...)`。
5. 拒绝：返回错误，不写文件，不记 undo。
6. 接受：再读一次磁盘。若内容已与审查前的 `before` 不同，拒绝写入。
7. 写文件，成功后再记 undo。

三端实现：

| 入口 | 实现 | 阻塞方式 |
| --- | --- | --- |
| CLI | `ConsoleFileReviewPrompt` | 读一行 |
| TUI | `TuiFileReviewPrompt`，覆盖层复用审批交互 | 事件循环等待按键 |
| Web | `WebFileReviewPrompt`，内部使用 `WebFileReviewBroker` | `CompletableFuture.join` |

Web 新增：

- `GET /api/state` 增加 `pendingReviews`
- `POST /api/reviews/{id}`，body：`{ "accepted": true/false, "feedback": "" }`
- SSE：`review_requested`、`review_resolved`

Diff 展示超过 200 行时 UI 可折叠，但确认针对完整修改。服务端传给 prompt 的仍是完整 Diff；截断只发生在展示层。

无交互环境一律拒绝写入。第四期无头模式再单独定义策略。

## 6. 接口变更

### 6.1 运行时

| 类型 | 变更 |
| --- | --- |
| `AgentLoop` | 无新公共方法；三端必须调用已有 `setCheckpointService` |
| `ToolContext` | 增加 `FileReviewPrompt fileReviewPrompt` |
| `DefaultTools` | 保留 `create()`；新增 `create(WorkspaceServices)`；注册新工具 |
| `WorkspaceServices` | 已装配检查点服务和 Git 查询服务 |
| `RuntimeAssembler` | 生产装配创建 `WorkspaceServices`，并把检查点服务交给三端 |
| `CheckpointTool` | 构造注入 `GitCheckpointService`；保留测试可走的 `DefaultTools.create()` |
| `GitStatusTool` / `GitDiffTool` / `GitLogTool` | 构造注入 `GitQueryService` |
| `TuiApp` / `AgentCodeWebServer` / `AgentLoop` | 现有公共构造器保持不变 |

### 6.2 工具 schema

`read_file`：

```json
{
  "type": "object",
  "properties": {
    "path": { "type": "string" },
    "startLine": { "type": "integer" },
    "limit": { "type": "integer" }
  },
  "required": ["path"]
}
```

`grep_files` 新增 `glob`、`regex`、`maxResults`。

`glob_files`：

```json
{
  "type": "object",
  "properties": {
    "pattern": { "type": "string" },
    "path": { "type": "string" },
    "maxResults": { "type": "integer" }
  },
  "required": ["pattern"]
}
```

`git_diff`：`path`、`staged`。`git_log`：`maxCount`。`git_status`：无必填参数。

### 6.3 Web API

| 方法 | 路径 | 作用 |
| --- | --- | --- |
| POST | `/api/sessions/{id}/cancel` | 取消该会话当前轮 |
| POST | `/api/reviews/{id}` | 提交 Diff 审查决定 |
| GET | `/api/state` | 增加 `pendingReviews` |
| GET | `/api/events` | 增加 `turn_cancelled`、`review_requested`、`review_resolved` |

取消接口在会话未运行时返回 409。审查 id 不存在时返回 404。

## 7. 时序图

### 7.1 一轮任务主路径

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as "CLI TUI Web"
  participant AgentLoop
  participant Ckpt as GitCheckpointService
  participant Model as ModelAdapter
  participant Tools as ToolRegistry
  participant Store as SessionStore

  User->>UI: 提交任务
  UI->>AgentLoop: runTurn messages
  AgentLoop->>Ckpt: createCheckpoint cwd turnCount
  alt 非 Git 仓库或打点失败
    Ckpt-->>AgentLoop: 跳过打点
  else 打点成功
    Ckpt-->>AgentLoop: commit hash
  end
  loop 直到最终回复、取消或步数上限
    AgentLoop->>AgentLoop: microcompact 必要时 compact
    AgentLoop->>Model: next messages listener
    Model-->>AgentLoop: AssistantStep 或 ToolCallsStep
    opt 工具调用
      AgentLoop->>Tools: execute name input context
      Tools-->>AgentLoop: ToolResult
    end
  end
  AgentLoop-->>UI: 更新后的 messages
  UI->>Store: save sessionId messages
  UI-->>User: 展示最终结果
```

### 7.2 检查点内部数据链路

```mermaid
sequenceDiagram
  autonumber
  participant AgentLoop
  participant Ckpt as GitCheckpointService
  participant Git as "git CLI"
  participant Repo as 仓库

  AgentLoop->>Ckpt: createCheckpoint cwd n
  Ckpt->>Git: rev-parse git-dir
  alt 不是仓库
    Ckpt-->>AgentLoop: 返回空
  else 是仓库
    Ckpt->>Repo: 复制 index 到临时文件
    Ckpt->>Git: 使用临时 index 执行 add
    Ckpt->>Git: write-tree
    Git-->>Ckpt: tree hash
    Ckpt->>Git: 读取 checkpoints 引用
    Ckpt->>Git: commit-tree
    Ckpt->>Git: update-ref checkpoints
    Ckpt->>Repo: 删除临时 index
    Ckpt-->>AgentLoop: commit hash
  end
```

### 7.3 写文件：权限与 Diff 确认

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant AgentLoop
  participant Tool as "写文件工具"
  participant Perm as PermissionManager
  participant Review as FileReviewService
  participant Prompt as FileReviewPrompt
  participant Disk as 工作区文件
  participant Undo as UndoStore

  AgentLoop->>Tool: run input context
  Tool->>Tool: 读取 before 并计算 after
  Tool->>Review: reviewAndWrite file before after
  Review->>Perm: canWrite file
  alt 路径未授权
    Perm-->>Review: false
    Review-->>AgentLoop: ToolResult.error
  else 路径已授权
    Review->>Review: unifiedDiff
    Review->>Prompt: review file verb diff
    Prompt-->>User: 展示 Diff
    User-->>Prompt: 接受或拒绝
    alt 拒绝
      Prompt-->>Review: rejected
      Review-->>AgentLoop: ToolResult.error 文件不变
    else 接受
      Prompt-->>Review: accepted
      Review->>Disk: writeString after
      Review->>Undo: save before
      Review-->>AgentLoop: ToolResult.ok diff
    end
  end
```

### 7.4 取消当前轮

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as "CLI TUI Web"
  participant AgentLoop
  participant Model as ModelAdapter
  participant Tools as ToolRegistry
  participant Store as SessionStore

  User->>UI: 提交任务
  UI->>AgentLoop: runTurn
  AgentLoop->>Model: next
  User->>UI: 取消
  UI->>AgentLoop: cancel
  Note over AgentLoop: cancelled 置为 true
  Model-->>AgentLoop: 当前请求返回
  AgentLoop->>AgentLoop: 发现 cancelled
  AgentLoop-->>UI: messages 加上 Interrupted
  UI->>Store: save
  UI-->>User: 回到可输入状态
```

Web 取消补充：

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant Page as "Web 前端"
  participant API as AgentCodeWebServer
  participant AgentLoop
  participant SSE as Events

  User->>Page: 点击停止
  Page->>API: POST sessions cancel
  API->>AgentLoop: cancel
  API-->>Page: 返回 ok
  AgentLoop-->>API: runTurn 返回
  API->>SSE: turn_cancelled
  SSE-->>Page: 打开输入框
```

### 7.5 模型检索仓库

```mermaid
sequenceDiagram
  autonumber
  participant Model as ModelAdapter
  participant AgentLoop
  participant Glob as glob_files
  participant Grep as grep_files
  participant Read as read_file
  participant Git as "git_status git_diff"

  Model->>AgentLoop: ToolCalls
  AgentLoop->>Glob: 按模式查找 Java 文件
  Glob-->>AgentLoop: 路径列表
  AgentLoop->>Grep: pattern glob regex
  Grep-->>AgentLoop: 命中行
  AgentLoop->>Read: path startLine limit
  Read-->>AgentLoop: 带行号的片段
  AgentLoop->>Git: status 与 diff
  Git-->>AgentLoop: 分支与 Diff
  AgentLoop->>Model: 工具结果进入下一轮
```

## 8. 数据链路

### 8.1 控制流与数据流

```mermaid
flowchart LR
  UserInput[用户输入] --> Messages[内存 messages]
  Messages --> AgentLoop
  AgentLoop --> CkptRef["refs/agentcode/checkpoints"]
  AgentLoop --> ModelReq[模型请求]
  ModelReq --> ModelResp[AgentStep]
  ModelResp --> ToolCall[ToolCall]
  ToolCall --> ToolResult[ToolResult]
  ToolResult --> Messages
  Messages --> SessionFile["~/.agentcode/projects/.../session.jsonl"]
  ToolCall --> Workspace[工作区文件]
  Workspace --> UndoDir[".agentcode/undo"]
```

### 8.2 各条数据落点

| 数据 | 产生位置 | 存储 | 消费者 |
| --- | --- | --- | --- |
| 对话消息 | 三端入口、`AgentLoop` | 内存，随后追加到会话 jsonl | 下一轮模型、界面回放 |
| 检查点 commit | `GitCheckpointService` | `refs/agentcode/checkpoints` | `checkpoint_list` / `checkpoint_restore` |
| 工具结果 | 各 Tool | 进入 `ToolResultMessage`；超长结果由 `ToolResultStorage` 落盘预览 | 模型、界面 |
| Diff 文本 | `FileReviewService` | 不单独落盘；确认前只在内存和 UI | 用户、接受后的工具结果 |
| undo 快照 | `UndoStore` | `<cwd>/.agentcode/undo/` | `undo` / `undo_list` / `undo_all` |
| 取消标志 | `AgentLoop.cancel` | 进程内 `volatile boolean` | `runTurn` 循环 |
| Web 待审查项 | `WebFileReviewBroker` | 进程内 map | 前端对话框 |
| Git 查询结果 | `GitQueryService` | 不落盘 | 模型 |

### 8.3 会话写入链路

```text
runTurn 返回
  -> 三端拿到新 messages
  -> SessionStore.save(sessionId, messages, alreadySavedCount)
  -> 只追加尚未落盘的消息
  -> 文件锁 + FileChannel.force
```

取消路径同样走这条链路。`(Interrupted)` 作为普通 `AssistantMessage` 追加。

### 8.4 读取链路

```text
模型发出 read_file
  -> ToolRegistry.execute
  -> 解析 path，校验工作区与 canRead
  -> 按行读取
  -> 附加行号和截断说明
  -> ToolResult.ok
  -> AgentLoop 写入 ToolResultMessage
  -> 下一轮模型请求带上该结果
```

## 9. 状态机

### 9.1 一轮执行

```mermaid
stateDiagram-v2
  [*] --> Idle
  Idle --> Checkpoint: 用户提交
  Checkpoint --> ModelCall: 打点结束或跳过
  ModelCall --> ToolExec: 返回工具调用
  ModelCall --> WaitingReview: 写工具进入 Diff 确认
  ModelCall --> Completed: 最终回复
  ToolExec --> ModelCall: 工具完成
  ToolExec --> WaitingReview: 写文件
  WaitingReview --> ToolExec: 用户接受或拒绝
  ModelCall --> Cancelling: cancel
  ToolExec --> Cancelling: cancel
  WaitingReview --> Cancelling: cancel 视为拒绝
  Cancelling --> Interrupted: 当前步骤结束
  Interrupted --> Idle: 会话已保存
  Completed --> Idle: 会话已保存
```

### 9.2 Diff 审查

```mermaid
stateDiagram-v2
  [*] --> Compare
  Compare --> Done: 内容相同
  Compare --> Permission: 内容不同
  Permission --> Done: 路径拒绝
  Permission --> Prompt: 路径允许
  Prompt --> Write: 用户接受
  Prompt --> Done: 用户拒绝或取消
  Write --> Undo: 写成功
  Undo --> Done
```

## 10. 错误处理

| 场景 | 处理 | 是否中断本轮 |
| --- | --- | --- |
| 检查点失败 | 日志，继续 | 否 |
| 非 Git 仓库打点 | 跳过 | 否 |
| 非 Git 仓库调用 Git 工具 | 返回说明文本 | 否 |
| 读越权路径 | `ToolResult.error` | 否 |
| 非法正则 | `ToolResult.error` | 否 |
| Diff 拒绝 | `ToolResult.error`，文件不变 | 否 |
| 无交互审查 | 拒绝写入 | 否 |
| 用户取消 | 追加 `(Interrupted)` 并保存 | 是，仅结束当前轮 |
| 会话保存失败 | 提示警告，保留内存消息 | 否 |

## 11. 安全与权限

1. 读、搜、glob、按文件 diff 都必须 `canRead`。
2. 写路径必须先 `canWrite`，再 Diff 确认。
3. 路径规范化后不得逃出工作区。
4. Git 工具只执行只读命令：`status`、`diff`、`log`、`rev-parse`。
5. 检查点使用临时 index，避免改写用户暂存区。
6. `checkpoint_restore(execute=true)` 仍走现有写权限检查。
7. Web 取消和审查接口只作用于本机会话，不新增鉴权；服务继续只监听本地端口。

## 12. 兼容性

1. `read_file` 仅传 `path` 时仍可用。
2. `grep_files` 仅传 `pattern` 时仍按子串搜索。
3. 现有 `checkpoint_list` / `checkpoint_restore` 名称和参数不变。
4. 会话 jsonl 格式不变。
5. TUI `/read`、`/grep` 继续可用。
6. 旧的 `DefaultTools.create()` 仍可调用；生产启动改为 `DefaultTools.create(WorkspaceServices)`。
7. 现有写文件测试必须改为注入 `AcceptingFileReviewPrompt`，否则会因默认拒绝而失败。只读测试可继续使用二参 `ToolContext`。

输出格式变化：`read_file` 增加行号。这是有意的行为变化，需要同步更新 `ReadFileToolTest` 和依赖全文内容的测试。TUI `/patch` 改为读取磁盘原文。

## 13. 实施顺序

按依赖从底向上，不要五项并行改入口。

| 步骤 | 内容 | 完成标志 |
| --- | --- | --- |
| 1 | 注入 `GitCheckpointService`，改造 `CheckpointTool` | 两轮对话后能列出两个检查点 |
| 2 | CLI / Web 取消；TUI 复查不再补写第二条 `(Interrupted)` | 三端可取消并保存 |
| 3 | `WorkspaceFileAccess` + 读取搜索工具 | 分页、正则、glob 测试通过 |
| 4 | `GitQueryService` 与三个 Git 工具 | 只读查询不改暂存区 |
| 5 | `FileReviewPrompt` 与三端 UI | 拒绝后文件不变 |

每步保持可运行。前一步的测试通过后再做下一步。

## 14. 测试方案

测试走公共接口，使用临时目录和真实 Git 仓库，不模拟内部私有方法。

| 编号 | 行为 | 入口 |
| --- | --- | --- |
| T1 | Git 仓库连续两轮产生两个检查点 | `AgentLoop` + 注入的 `GitCheckpointService` |
| T2 | 打点前后 staged 文件仍为 staged | `GitCheckpointService` |
| T3 | 非 Git 目录 `runTurn` 成功 | `AgentLoop` |
| T4 | `cancel` 后不再执行后续工具 | `AgentLoop` |
| T5 | 取消后会话含 `(Interrupted)` | `SessionStore` |
| T6 | 大文件默认只返回前 400 行 | `read_file`，参数 `startLine` / `limit` |
| T7 | `regex=true` 与非法正则 | `grep_files` |
| T8 | `glob_files` 匹配 `**/*.java` | `glob_files` |
| T9 | `git_status` / `git_diff` / `git_log` 输出稳定 | Git 工具 |
| T10 | Git 工具调用后暂存区不变 | Git 工具 |
| T11 | Diff 拒绝后文件与 undo 都不变 | `FileReviewService` |
| T12 | Diff 接受后文件更新且 undo 可恢复 | 写工具 + `undo` |
| T13 | Web cancel 与 review API | `AgentCodeWebServer` |

界面手工验收沿用产品设计第 13 节的 7 步场景。

## 15. 风险与对策

| 风险 | 影响 | 对策 |
| --- | --- | --- |
| CLI 把执行中 Ctrl+C 仍当成退出 | 无法取消 | 区分“等待输入”和“本轮执行中”两种信号语义 |
| Web 取消时 loop 引用为空 | 取消无效 | `startTurn` 创建后立即保存引用，`finally` 清空 |
| Diff 确认与权限弹窗叠在一起 | 用户分不清两次询问 | 文案明确：先问路径，再问这一次 Diff |
| `read_file` 行号导致旧测试失败 | 回归失败 | 同步改测试，不保留双格式 |
| 检查点在大仓库上较慢 | 每轮启动变慢 | 保持 15 秒超时；失败不阻断 |
| TUI 取消后重复写入 interrupted | 会话脏数据 | 以 `AgentLoop` 返回结果为准，TUI 不再补写 |

## 16. 验收标准

第一期完成需同时满足：

1. 三端在 Git 仓库中每轮自动打点，且不改变用户暂存区。
2. 三端可取消当前轮，会话可恢复，随后可继续对话。
3. 模型可通过 glob、搜索、分页读取认识仓库。
4. 模型可通过三个 Git 只读工具查看状态、Diff 和日志。
5. 写文件必须先通过路径权限，再通过 Diff 确认。
6. 拒绝 Diff 后磁盘内容不变。
7. 相关自动化测试通过。

## 17. 封装、可用性与调用方影响

第一期会改已有封装，但公共入口以兼容为先。新增能力通过新类型和新重载扩展，不把旧调用方一次性打断。

### 17.1 封装原则

1. 旧公共构造器和方法保留：`DefaultTools.create()`、`new ToolContext(cwd, permissions)`、`new AgentLoop(...)`、`new TuiApp(...)`、`AgentCodeWebServer` 现有构造器。
2. 新依赖通过重载或 `withXxx` 传入，不强迫所有调用方立刻改签名。
3. 默认行为失败关闭：未提供审查提示时拒绝写入，不静默落盘。
4. 包装层只增加关口，不把 Git 命令、Diff 算法、会话格式泄漏给界面。
5. 后续要加计划模式、忽略规则、无头审查策略时，只替换 `FileReviewPrompt`、`WorkspaceFileAccess` 或工具注册，不改 `AgentLoop` 主循环结构。

### 17.2 调用方影响

| 调用方 | 现有用法 | 影响 | 处理 |
| --- | --- | --- | --- |
| `AgentCodeCli` | 通过 `RuntimeAssembler` 取得工具和模型 | 生产路径必须接检查点和审查提示 | `RuntimeAssembler` 创建 `WorkspaceServices`；CLI 创建 loop 后 `setCheckpointService`，P1-04 再 `withFileReviewPrompt(ConsoleFileReviewPrompt)` |
| `RuntimeAssembler` | `DefaultTools.create()` 后追加 MCP | 需要带上同一份 `WorkspaceServices` | 改为 `DefaultTools.create(services)`，装配结果带上检查点服务 |
| `TuiApp` | 构造器接收已创建的 `ToolRegistry` | 旧构造器保留；内部创建的 `ToolContext` 必须带 TUI 审查提示 | `configureExecutionWorkspace` 和 `switchModel` 里 `setCheckpointService`，P1-04 创建上下文时附带 `TuiFileReviewPrompt` |
| `TuiCommands` | 快捷命令直接 `new ToolContext(...)` | `/write` `/edit` `/patch` 会写文件 | 改为使用带审查提示的上下文；`/patch` 读磁盘原文 |
| `AgentCodeWebServer` | 每轮 `new ToolContext(...)` | 构造器不变 | `startTurn` 创建带 `WebFileReviewPrompt` 的上下文，并 `setCheckpointService` |
| `WebLauncher` | 通过 `RuntimeAssembler` 创建 Web 工作区 | 需要把检查点服务传入 `Workspace` | 装配结果带上检查点服务 |
| `AgentCodeWebServerTest` | 五参构造器 + `DefaultTools.create()` | 构造器保持可用 | 测试不改构造方式 |
| `ToolRegistryTest` 等写文件测试 | `DefaultTools.create()` + 二参 `ToolContext` | 默认拒绝后测试会失败 | 测试上下文改为 `withFileReviewPrompt(AcceptingFileReviewPrompt)` |
| `CheckpointToolTest` | `DefaultTools.create()` | 无参入口保留 | 继续可用 |
| `AgentLoopTest` | 不写文件 | 基本无影响 | 如需验证打点，再注入检查点服务 |
| `MockModelAdapter` | 可能调用 `read_file` | 输出多行号 | Mock 只把结果回传，不解析文件原文 |
| 模型 | 旧参数 `path`、`pattern` | 继续可用 | 新参数为增量；`startLine` 同时接受 `offset` |
| MCP 追加工具 | `tools.addTools(...)` | 无影响 | 仍在 `DefaultTools.create` 之后追加 |

### 17.3 明确不纳入 Diff 确认的写操作

下面这些操作会改文件，但第一期不走 `FileReviewPrompt`：

| 操作 | 原因 | 仍保留的保护 |
| --- | --- | --- |
| `undo` / `undo_all` | 用户或模型明确要求回退，已有 undo 记录 | `canWrite` |
| `checkpoint_restore(execute=true)` | 已有预览/`execute` 两段确认 | `canWrite` |
| TUI 以外的内部测试写入 | 由测试注入接受策略 | 测试自己负责 |

`write_file`、`edit_file`、`patch_file`、`modify_file` 必须走 Diff 确认。

### 17.4 可用性要求

| 封装 | 失败时 | 调用方看到的结果 |
| --- | --- | --- |
| `GitCheckpointService.createCheckpoint` | 非仓库、git 失败、超时 | 返回 empty，本轮继续 |
| `GitQueryService` | 非仓库 | 工具成功返回说明，不抛到循环外 |
| `GitQueryService` | 命令失败 | `ToolResult.error`，本轮继续 |
| `FileReviewPrompt` | 用户拒绝、取消、提示异常 | 不写文件，不记 undo，工具错误返回模型 |
| `WorkspaceFileAccess` | 越权、越界、不存在 | 工具错误，不泄露内容 |
| `AgentLoop.cancel` | 模型或当前工具尚未结束 | 置位后尽快结束本轮，会话仍保存 |

审查提示实现必须可重入：Web 可能同时只有一个会话在跑，但仍用独立 future，取消时完成该 future，避免 `join` 永久阻塞。

### 17.5 扩展点

后续阶段可以在不改调用方主流程的前提下扩展：

- 新的 `FileReviewPrompt`：无头模式自动接受或按策略拒绝
- `WorkspaceFileAccess`：第二期接入忽略文件和敏感路径
- `WorkspaceServices`：以后增加只读诊断服务或 LSP，而不改 `DefaultTools.create()` 的旧签名
- `GitQueryService`：继续保持只读，写操作仍留在 Web 的 `GitWorktreeService`

## 18. 设计模式与实现复用

第一期实现必须复用 [设计规范](design-standards.md)。本节只说明这些模式在本期如何落地，不另写一套规则。

| 模式 | 本期落点 | 实现时的检查 |
| --- | --- | --- |
| Strategy | `FileReviewPrompt` | 工具内不出现界面分支 |
| Adapter | CLI / TUI / Web 审查提示 | 只转换输入输出 |
| Factory | `WorkspaceServices`、`DefaultTools.create` | 三端启动走同一装配顺序 |
| Facade | `FileReviewService`、`GitQueryService`、`WorkspaceFileAccess` | 调用方不直接执行 git 写查询以外的内部命令 |
| Pipeline | `reviewAndWrite` | 四个写工具不得跳过审查 |
| Null Object | `RejectingFileReviewPrompt`、`AcceptingFileReviewPrompt` | 生产缺省拒绝，测试显式接受 |
| Cooperative Cancellation | `AgentLoop.cancel()` | 三端只置位取消标记；新一轮开始前由调用方 `resetCancellation()` |
| Registry / Command / Observer | 现有工具注册表、工具接口、循环监听器 | 新工具和新事件继续走旧扩展点 |

不在本期引入 DI 容器、通用中间件框架或事件总线。若实现中发现规范不够用，先更新 `design-standards.md`，再继续后续条目。

## 19. 参考

- [设计规范](design-standards.md)
- [第一期产品设计方案](phase1-design.md)
- [产品计划清单](product-plan.md)
- `src/main/java/com/agentcode/core/AgentLoop.java`
- `src/main/java/com/agentcode/git/GitCheckpointService.java`
- `src/main/java/com/agentcode/tools/FileReviewService.java`
- `src/main/java/com/agentcode/permissions/PermissionManager.java`
