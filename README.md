# AgentCode

AgentCode 是一个基于 **Java 21** 的本地 AI 编程代理。你可以在自己的仓库里让它读代码、改文件、跑命令、查 Git，并用 CLI、全屏 TUI 或浏览器工作台看完整过程。

它适合三类人：想快速体验本地 Coding Agent 的开发者、想学习 Agent 循环怎么落地的同学，以及希望在 JVM 环境里扩展工具、权限和会话能力的团队。

![AgentCode 运行时总览](instruction/readme/architecture.png)

## 你能得到什么

- **三端共用一套运行时**：CLI、TUI、Web 走同一个 Agent Loop、工具注册、权限和会话存储。Web 前端由 Java 服务直接托管，不用再起 Node / Vite。
- **先体验，再接模型**：`--mock` 不需要 API Key，就能打开界面、看工具轨迹和审批流程。
- **改代码前先确认**：写文件会先出 Diff；高风险命令会先审批。拒绝后，原因会回到模型，方便它改下一步。
- **过程可追踪、可恢复**：会话可保存、恢复、分支，并和 Git Worktree 绑定。每轮开始前会打检查点，失败时会给出下一步。
- **上下文会自动收缩**：长文件分页读取，超长工具结果落盘，接近窗口上限时自动压缩。

当前主攻 **macOS** 日常可用。Windows 可以运行，但命令隔离暂不做。

## 五分钟上手

![五分钟上手路径](instruction/readme/quickstart.png)

环境要求：JDK 21、Maven。先确认：

```bash
java -version
mvn -version
```

### 1. 用 Mock 启动，不需要 API Key

在仓库根目录执行：

```bash
# Web 工作台，推荐第一次体验
mvn exec:java "-Dexec.args=--mock --web --web-port 0"

# 全屏 TUI
mvn exec:java "-Dexec.args=--mock --tui"

# 行式 CLI
mvn exec:java "-Dexec.args=--mock"
```

Web 启动后，终端会打印本机地址，例如 `http://127.0.0.1:xxxxx/`。用浏览器打开即可。`--web-port 0` 表示自动选择空闲端口。

也可以先打包，再直接跑：

```bash
mvn package -DskipTests
java -jar target/agentcode-0.1.0-SNAPSHOT-shaded.jar --mock --web --web-port 0
```

### 2. 发一条任务，看它怎么工作

打开工作台后，新建对话，发一条只读任务，例如：

```text
请只读介绍这个仓库：它是什么、怎么启动、顶层有哪些目录。不要修改任何文件。
```

你会看到 Markdown 回答、可展开的工具过程，以及右侧的 Token、Todo 和运行状态。

![Web 工作台对话](instruction/readme/web-chat.png)

如果弹出命令或 Diff 确认，先处理弹窗，不要重复发送。Mock 模式只能演示界面和循环，真正改代码、解释仓库需要接入真实模型。

### 3. 接入真实模型

真实模型至少需要服务地址、Key 和模型名。协议可选 `anthropic`、`openai` 或 `mock`；不写协议时按 Anthropic 兼容处理。

macOS / Linux：

```bash
export AGENTCODE_BASE_URL="https://api.anthropic.com"
export AGENTCODE_AUTH_TOKEN="your-api-key"
export AGENTCODE_MODEL="your-model-name"
export AGENTCODE_PROTOCOL="anthropic"
export AGENTCODE_STRIP_THINKING=true
mvn exec:java "-Dexec.args=--web --web-port 0"
```

Windows PowerShell：

```powershell
$env:AGENTCODE_BASE_URL="https://api.anthropic.com"
$env:AGENTCODE_AUTH_TOKEN="your-api-key"
$env:AGENTCODE_MODEL="your-model-name"
$env:AGENTCODE_PROTOCOL="anthropic"
$env:AGENTCODE_STRIP_THINKING="true"
mvn exec:java "-Dexec.args=--web --web-port 0"
```

也可以写入用户级 `~/.agentcode/settings.json`，或项目级 `.agentcode/settings.json`。仓库只提供不含真实密钥的样例 [settings.json.example](settings.json.example)。项目级配置已被 Git 忽略，不要把真实 Token 提交进仓库。

```json
{
  "baseUrl": "https://api.anthropic.com",
  "authToken": "your-api-key",
  "model": "your-model-name",
  "protocol": "anthropic",
  "maxOutputTokens": 4096,
  "maxRetries": 4,
  "modelTimeoutSeconds": 600,
  "contextWindow": 200000,
  "stripThinking": true,
  "openaiSupportsImages": false
}
```

配置优先级由低到高为：默认值、环境变量、项目配置、用户配置、命令行参数。`stripThinking` 用来适配不同模型：Anthropic 通常设为 `true`，需要原样回传 thinking 的模型设为 `false`。

## 在任意项目里启动

仓库自带启动脚本。第一次运行如果还没有 shaded JAR，脚本会先执行 `mvn package -DskipTests`。当前目录会自动成为工作区。

macOS / Linux：

```bash
bin/agentcode --web
bin/agentcode --tui
bin/agentcode --cwd /path/to/another-project --web
```

Windows：

```powershell
bin\agentcode.bat --web --web-port 0
bin\agentcode.bat --tui
bin\agentcode.bat --cwd D:\path\to\another-project --web
```

如果希望在任意终端直接输入 `agentcode`，把本仓库的 `bin` 目录加入 PATH。之后可以先进入目标项目，再运行：

```bash
cd /path/to/my-project
agentcode --web
```

发布包或快捷方式更适合：

```bash
agentcode --choose-folder --web
```

它会先弹出系统目录选择器，选好项目后再打开 Web 工作台。

无头跑完一轮就退出：

```bash
agentcode --mock -p "总结当前仓库的模块划分"
agentcode -p "找出启动入口" --output-format json
```

`-p` 不能和 `--web`、`--tui`、`--choose-folder` 一起用。`--web` 和 `--tui` 也不能同时使用。

## 一轮任务怎么走完

![一轮任务怎么走完](instruction/readme/agent-loop.png)

默认模式是 **改前询问**：读文件通常可以直接做，改文件和部分命令要你确认。会话里可以切换五种模式：

| 模式 | 命令 | 适合什么时候 |
| --- | --- | --- |
| 计划 | `/mode plan` 或 `--mode plan` | 先出方案，确认后再动手 |
| 只读 | `/mode readonly` 或 `--mode readonly` | 只看代码、不改仓库 |
| 改前询问 | `/mode ask` 或 `--mode ask` | 日常默认，改前先问 |
| 本轮允许编辑 | `/mode edit` 或 `--mode edit` | 这一轮里改文件少打断 |
| 全部询问 | `/mode ask-all` 或 `--mode ask-all` | 每一步都要确认 |

CLI / TUI 里输入 `/help` 可查看命令。常用的还有 `/tools`、`/status`、`/mode`、`/resume`、`/fork`、`/compact`、`/roles`、`/deliver`。

日常改文件、修缺陷或只要评估，仍走上面的模式。要做一项需求并走设计门禁时，CLI / TUI 发送 `/deliver` 并写上目标，Web 直接说“进入交付”。拿不准时，本轮只询问走交付还是日常处理。产品设计未确认前不写技术设计，技术设计未确认前不改业务代码。

## Web 工作台

Web 只监听本机地址。页面和 API 由同一个 Java 进程提供。

- **对话**：左侧按会话和分支组织历史。最终回答用 Markdown 渲染；思考过程和工具调用结束后会收起，需要时再展开。
- **Git**：右侧可看当前仓库的分支轨迹、未暂存文件，以及暂存、提交、推送。提交只写本地仓库，推送前需要自己配好远端和凭据。
- **评估**：可按当前会话或当前项目查看 Token 趋势、工具正确率和经验命中率。
- **审批**：需要授权时会出现确认框。可选仅本次、本轮允许或始终允许。没有处理完待审批项时，不要重复发送。

![Git Worktree 面板](instruction/readme/web-git.png)

![评估面板](instruction/readme/web-eval.png)

页面数据没更新时，先确认 Java 进程还在，再刷新浏览器。Git 面板读当前工作区；评估和经验读本地持久化数据。

## 核心能力

- 文件、搜索、命令、网络、Todo、记忆、后台任务和只读 Git 工具
- 权限审批、Diff 审查、Git 检查点、撤销和 Worktree
- 会话保存、恢复、分支和上下文压缩
- 多级项目指令、Skills、MCP 和项目 Hooks
- 仓库结构摘要；`read_file` 也可读取常见图片和 PDF 文本
- Reflexion 自反思和 ACE Bullet 经验记忆
- Anthropic 兼容、OpenAI 兼容和 Mock 三种模型接入

管理命令：

```bash
agentcode skills list
agentcode mcp list
agentcode mcp serve
```

`agentcode mcp serve` 会通过标准输入输出对外提供只读工具。

## 上下文预算

这些收缩会自动发生，不用单独打开开关。

| 层 | 何时触发 | 你会看到什么 |
| --- | --- | --- |
| 分页读取 | `read_file` 未指定范围，且文件超过 400 行 | 只返回前 400 行，并提示下一段从哪一行继续 |
| 工具结果落盘 | 单条结果超过 50,000 字符，或同一批可见结果合计超过 200,000 字符 | 对话里保留说明、落盘路径和预览 |
| 微压缩 | 每一步调用模型前，估算上下文达到窗口的 50%，且可压缩工具结果多于 3 条 | 较早的读取、搜索、命令和网页结果变成已清理标记，最近 3 条保留 |
| 完整压缩 | 本轮第一次调用模型前，上下文达到窗口 80% 或 95% | 较早对话收成摘要，最近 8 条原文保留 |

落盘文件保存在 `~/.agentcode/tool-results/`，不写进项目仓库。完整压缩失败时，本轮继续使用压缩前的对话。

## 数据位置

- 会话：`~/.agentcode/projects/`
- 用户记忆：`~/.agentcode/memory/`
- 用户配置：`~/.agentcode/settings.json`
- 权限配置：`~/.agentcode/permissions.json`
- 项目评估：`<project>/.agentcode/evaluation/`
- 项目经验：`<project>/.agentcode/bullets/`

可用环境变量 `AGENTCODE_HOME` 改用户数据目录。

## 项目结构

```text
src/main/java/com/agentcode/
  core/           Agent Loop 和核心消息类型
  cli/            命令行入口、无头任务和启动分流
  model/          模型适配器
  tool/ tools/    工具接口、注册表和内置工具
  tui/            全屏终端界面
  web/            Web API 与静态资源服务
  permissions/    权限审批
  mode/           五种会话模式
  context/        上下文统计、落盘和压缩
  session/        会话保存、恢复和分支
  git/            Git 检查点与 Worktree
  sandbox/        命令隔离
  skills/ mcp/    Skills 与 MCP
  reflection/     Reflexion 自反思
  curator/        ACE Bullet 经验合并
  memory/         持久化记忆
  instructions/   多级指令加载
src/main/resources/web/  Web 前端静态资源
bin/                     启动和 Windows 打包脚本
instruction/             设计文档和说明
```

## 失败时先看这里

| 现象 | 先做什么 |
| --- | --- |
| `java` 或 `mvn` 找不到 | 安装 JDK 21 和 Maven，并确认它们在 PATH 里 |
| Mock 能开，真实模型失败 | 检查 `baseUrl`、`authToken`、`model`、`protocol`，以及 Key 是否有效 |
| 提示未配置模型地址或 API Key | 设置环境变量，或写入 `~/.agentcode/settings.json` |
| Web 地址打不开 | 看启动终端是否还在运行，再用它打印的地址访问 |
| 页面一直停在待确认 | 先处理审批或 Diff 弹窗，不要重复发送同一条消息 |
| 想换一个项目目录 | 用 `--cwd` 重新启动，或在 Web 里切换工作区 |

安全边界见 [SECURITY.md](SECURITY.md)。默认只把当前工作区视为文件工具的可读范围；写文件和高风险命令需要确认。不要在不受信任的仓库里开启自动批准，也不要把生产密钥放进项目文件。

## 继续阅读

- 更细的启动、配置和工作台说明：[instruction/agentcode-detailed.md](instruction/agentcode-detailed.md)
- Web 工作台分项说明：[instruction/web-workbench.md](instruction/web-workbench.md)
- 产品目标、对标基线和实现顺序：[instruction/product-plan.md](instruction/product-plan.md)
- 设计规范：[instruction/design-standards.md](instruction/design-standards.md)
- 配置样例：[settings.json.example](settings.json.example)
