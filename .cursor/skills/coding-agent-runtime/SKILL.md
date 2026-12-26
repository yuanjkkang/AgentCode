---
name: coding-agent-runtime
description: Explains local coding-agent runtime layering, request flow, and fail-closed behavior. Use when changing the agent loop, tools, permissions, modes, context, sessions, commands, hooks, subagents, or CLI/TUI/Web wiring, or when explaining coding-agent principles. Do not use for unrelated product work.
---

# 运行时

版本：1.0
适用范围：本仓库。后期拷贝到其他项目时，先看目标项目自己的规则。

本 Skill 只说明本地 Coding Agent 运行时。它不授权跳过 `design-driven-delivery` 的设计门禁。普通业务需求不得改走运行时改造。

## 何时使用

仅当任务涉及循环、工具、权限、模式、上下文、会话、命令、Hooks、子代理，或 CLI / TUI / Web 接线，或要对照讲解 Coding Agent 原理时使用。

与 Agent 运行时无关的需求，停止使用本 Skill，只按交付方法 Skill 继续。

## 分层

| 层 | 职责 | 禁止 |
| --- | --- | --- |
| 交互层 | 采集输入、展示结果、实现提示策略 | 编写工具算法、直接改持久化内部状态 |
| 运行时循环 | 一轮模型与工具循环、取消、检查点触发 | 渲染、会话文件格式 |
| 工具与领域服务 | 文件、权限、审查、记忆等领域规则 | 依赖具体界面类 |
| 存储 | 会话、撤销、权限、评估 | 反向调用界面 |

核心规则放在运行时和领域服务。各端只提供 Adapter。细节和本仓库示例见 [layers.md](layers.md)。

## 一轮请求

输入进入交互层后：模式裁剪可用工具，模型决定回复或调用工具，工具经权限或审查后执行。Hooks 可在工具前后介入。只读探索使用独立子循环，主会话只收回摘要和路径。监听器把进度、结果和结束状态回写到当前界面。

## 失败关闭

无交互、无权限、审查失败时，默认不写文件，不执行高风险命令。缺省提示策略必须安全。失败时让用户看到原因和下一步，而不是静默继续。

## 扩展方式

- 新界面：新增 Adapter，不把核心规则写进界面。
- 新工具：实现同一工具契约，进入 Registry。
- 新策略：走既有扩展点，例如模型适配、权限提示、文件审查提示。
- 不另起一套同类机制。

## 改动规则

先按分层定位落点，再决定是否新增扩展点。只写可复用原理和本仓库已确认边界，不把某一期的临时实现细节写成永久规则。

实现中若发现运行时约定有问题，先改本 Skill 和对应规范，再继续改代码。AgentCode 路径、命令名和包名在参考文件里标成示例，拷贝到其他 Agent 项目时替换。

## 检查清单

- [ ] 当前任务确实是运行时改动或原理讲解
- [ ] 已先遵守交付方法 Skill 的设计门禁
- [ ] 改动落在正确的一层
- [ ] 失败关闭没有被界面绕开
- [ ] 没有把某一期临时实现写成永久规则

## 维护记录

- 2026-12-26：首次落地 1.0。固定分层、一轮请求、失败关闭和扩展方式。
- 2026-12-26：补充模型协议停在适配器工厂，失败说明由各端共用同一份文本。不升主版本。
