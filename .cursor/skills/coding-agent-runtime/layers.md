# 分层与请求链路

本文写可复用原理。括号中的名字是 AgentCode 示例，拷贝到其他 Agent 项目时替换。

## 分层

```mermaid
flowchart TD
  ui[交互层 CLI TUI Web] --> loop[运行时循环 AgentLoop]
  loop --> tools[工具与领域服务]
  tools --> store[存储]
  loop --> ui
```

- 交互层示例：`cli`、`tui`、`web`。只做 Adapter。
- 运行时循环示例：`core` 包中的 `AgentLoop`。
- 工具契约示例：`tool`；内置实现示例：`tools`。
- 存储示例：会话、undo、权限、评估。

## 改文件审批落在哪一层

改文件审批落在权限或审查契约，不落在 CLI / TUI / Web 各自实现。

AgentCode 示例：`write_file`、`edit_file`、`patch_file`、`modify_file` 一律走 `FileReviewService` 管道。三端只提供 Prompt Adapter，例如 `ConsoleFileReviewPrompt`、`TuiFileReviewPrompt`、`WebFileReviewPrompt`。缺省审查策略失败关闭：未注入提示时拒绝写入。

```mermaid
flowchart LR
  writeTool[写文件工具] --> pipeline[FileReviewService]
  pipeline --> prompt[各端 Prompt Adapter]
  prompt --> pipeline
  pipeline --> disk[落盘前复核后写入]
```

## 一轮请求

```mermaid
sequenceDiagram
  participant UI as 交互层
  participant Loop as AgentLoop
  participant Mode as 模式裁剪
  participant Model as 模型
  participant Tool as 工具
  participant Review as 权限或审查
  participant Hook as Hooks
  participant Listener as 监听器

  UI->>Loop: 用户输入
  Loop->>Mode: 按当前模式和本轮目标裁剪工具
  Loop->>Model: 带可见工具列表请求
  Model-->>Loop: 文本或工具调用
  Loop->>Hook: PreToolUse
  Loop->>Review: 需要时审批或 Diff 审查
  Review-->>Loop: 允许或拒绝
  Loop->>Tool: 执行
  Loop->>Hook: PostToolUse
  Loop->>Listener: 进度和结果
  Loop->>Hook: Stop
  Loop-->>UI: 本轮结束
```

模式裁剪示例：`mode` 包。本轮目标判定也放在 `mode` 包。交付阶段和写入范围示例：`delivery` 包。命令隔离示例：`sandbox` 包。审批决定要不要跑，沙箱决定跑起来能碰到什么。用户只要评估时，运行时按允许名单拦截写入、命令和非只读 MCP。进入交付路径后，运行时再按当前阶段收窄可写范围。本轮成功改文件后，主循环可在结束前用同一条命令管道补跑验证；评估轮和子循环不自动验证。

## Hooks 与只读探索

- Hooks 落在 `hooks` 包。只读当前执行工作区配置，按 argv 运行，不另开审批。
- 只读探索落在 `subagent` 包。独立上下文，主会话只收回摘要和路径。同一批全是探索时限制并行数量。

## 失败关闭

无交互、无权限、审查失败时，不写文件，不执行高风险命令。用户只要评估时，本轮写入、命令和非只读 MCP 同样失败关闭。无头入口若需要人回答，立即失败关闭，不沿用“没有控制台时改文件默认允许一次”。对外 MCP 同样失败关闭：只读工具可列出，写文件和跑命令只认已保存允许规则。

## 扩展

新界面加 Adapter。新工具进 Registry。新策略走 `ModelAdapter`、`PermissionPrompt`、`FileReviewPrompt` 这类既有扩展点。模型协议选择停在适配器工厂，循环只依赖模型适配器。启动装配示例：`RuntimeAssembler` 创建工作区服务，再交给工具工厂和循环。失败说明由各端 Adapter 展示，原因和下一步共用同一份文本。
