# 仅本项目约定

这些约定只约束 AgentCode 本仓库。拷贝到其他项目时，先换成目标项目自己的规则；没有对应规则时，不要把下面各条当成那个项目的默认动作。

## 构建与测试

- 语言与构建：Java 21，Maven。
- 全量测试命令：`mvn clean test`。
- 本项目默认测试先行。完成前给出新鲜验证证据。

## 目录保护

- 项目根目录下的 `src` 是 AgentCode 本体。日常 AI Agent 运行时不得修改 `src`。
- 开发或实现新功能时允许修改 `src`，完成后恢复保护约定。
- 运行时 Skill 位于 `.agentcode/skills/`，与本目录的 Cursor Skill 分开，互不替换。

## 注释与文档

- 代码注释一律使用中文。类型名、方法名、命令和对外协议保持原样。
- 设计与实现遵循 `instruction/design-standards.md`。
- 产品计划见 `instruction/product-plan.md`。

## 安全

- 真实 Token 和密钥不得写入仓库。示例只用占位符。
- 安全问题按 `SECURITY.md` 处理。
