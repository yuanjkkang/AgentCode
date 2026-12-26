# AgentCode 详细说明

## 启动

环境要求：JDK 21、Maven 3.9+。

```bash
# 运行测试
mvn test

# Mock 模式启动 TUI，不需要 API Key
mvn exec:java "-Dexec.args=--mock --tui"

# 启动单进程 Web 工作台
mvn exec:java "-Dexec.args=--mock --web --web-port 0"

# 构建并运行 shaded JAR
mvn package -DskipTests
java -jar target/agentcode-0.1.0-SNAPSHOT-shaded.jar --tui
```

## 模型 Key 与配置

真实模型模式至少需要配置模型服务地址、认证 Key 和模型名称。PowerShell 示例：

```powershell
$env:AGENTCODE_BASE_URL="https://api.anthropic.com"
$env:AGENTCODE_AUTH_TOKEN="your-api-key"
$env:AGENTCODE_MODEL="your-model-name"
$env:AGENTCODE_STRIP_THINKING="true"
mvn exec:java "-Dexec.args=--web --web-port 0"
```

macOS / Linux：

```bash
export AGENTCODE_BASE_URL="https://api.anthropic.com"
export AGENTCODE_AUTH_TOKEN="your-api-key"
export AGENTCODE_MODEL="your-model-name"
export AGENTCODE_STRIP_THINKING=true
mvn exec:java "-Dexec.args=--web --web-port 0"
```

也可以写入用户级 `~/.agentcode/settings.json` 或项目级 `.agentcode/settings.json`。仓库只提供不含真实密钥的样例 [settings.json.example](../settings.json.example)。项目级 `.agentcode/settings.json` 已被 Git 忽略，不要把真实 Token 提交进仓库。

```json
{
  "baseUrl": "https://api.anthropic.com",
  "authToken": "your-api-key",
  "model": "your-model-name",
  "maxOutputTokens": 4096,
  "maxRetries": 4,
  "modelTimeoutSeconds": 600,
  "contextWindow": 200000,
  "stripThinking": true
}
```

配置优先级由低到高为：默认值、环境变量、项目配置、用户配置、CLI 参数。`stripThinking` 用于适配不同模型对 extended thinking 的要求：Anthropic 通常设为 `true`，需要原样回传 thinking block 的模型设为 `false`。

## 在任意目录启动

项目自带 `bin` 启动脚本，会把当前目录作为工作区：

```powershell
bin\agentcode.bat --web --web-port 0
bin\agentcode.bat --tui
bin\agentcode.bat --cwd D:\path\to\another-project --web --web-port 0
```

如果希望在任意终端直接输入 `agentcode`，将项目的 `bin` 目录加入用户 PATH：

```powershell
[Environment]::SetEnvironmentVariable(
  "Path",
  [Environment]::GetEnvironmentVariable("Path", "User") + ";D:\JAVA\git-pro\AgentCode\bin",
  "User"
)
```

重新打开终端后即可使用：

```powershell
agentcode --web --web-port 0
agentcode --tui
agentcode --cwd D:\path\to\another-project
agentcode --choose-folder --web
```

其中 `agentcode --web` 会自动把你执行命令时所在的目录作为当前工作区。例如先进入任意项目目录，再运行：

```powershell
cd D:\workspace\my-project
agentcode --web
```

Web 服务启动后，终端会打印本地访问地址。`--web-port 0` 是默认值，表示自动选择空闲端口；也可以指定固定端口，例如 `agentcode --web --web-port 8080`。

发布版双击启动时建议使用 `--choose-folder --web`：AgentCode 会先弹出系统目录选择器，用户选定项目后再启动 Web 工作台。该选项也适合安装包快捷方式；命令行和 TUI 不使用它时，仍按当前目录或 `--cwd` 工作。

项目提供了 Windows 打包脚本，可直接生成绿色版目录：

```powershell
bin\package-release.ps1
```

生成安装程序则执行：

```powershell
bin\package-release.ps1 -Type exe
```

## 交互方式

AgentCode 提供普通 CLI、全屏 TUI 和 Web 工作台。三者共享 Agent Loop、工具注册、会话存储、权限和评估数据；Web 工作台的静态资源与 API 由同一个 Java 服务提供，不需要单独运行前端服务。

## Web 工作台使用指南

### 会话与对话

- 左侧历史按父会话和分支组织；未发送消息的新会话不会无限创建。
- 当前会话、对话记录和输入框分别管理滚动，刷新或切换分支不会抢夺用户正在查看的位置。
- 最终回答使用 Markdown 渲染；思考过程和工具调用在任务结束后收缩，用户可以按需展开。

### Git Worktree 与提交

右侧 Worktree 面板展示当前项目的真实 commit graph、分支颜色、未暂存文件和本地提交状态。暂存、提交和推送是独立操作：提交只写入本地仓库，推送前需要配置远端与凭据。分支节点与会话分支保持绑定，点击节点只更新图，不会重建文件状态面板。

### 评估与经验

评估页按当前会话或当前项目读取本地持久化数据，包含 Token 使用趋势、缓存命中 Token、工具正确率和经验命中率。图表支持按日期筛选，并可在自适应时间范围和全天时间范围之间切换。反思条目可以打开 Markdown 弹窗查看对应 Bullet。

### 权限

执行需要授权的命令时，Web 会显示审批入口。可以选择仅本次、当前轮次或始终允许；没有审批时不要重复发送消息，先处理待审批项。

### 诊断

出现页面数据未更新时，先确认 Java Web 服务仍在运行，再刷新页面。Git 面板的数据来自当前工作区，评估和反思面板按当前会话或项目范围读取本地持久化数据。

## 核心能力

- 文件、命令、网络、Todo、记忆、后台任务和 Git 工具
- 权限审批与统一 Diff review
- Git checkpoint、undo 和 Worktree 状态管理
- 会话保存、恢复、分支和上下文压缩
- 多级项目指令、Skills 和 MCP
- 仓库结构摘要，以及分页读取、超长结果落盘和上下文压缩
- Reflexion 自反思与 ACE Bullet 结构化经验记忆

## 上下文预算

三层收缩同时存在。用户不需要单独打开开关。

| 层 | 何时触发 | 看到什么 |
| --- | --- | --- |
| 分页读取 | `read_file` 未指定范围，且文件超过 400 行 | 只返回前 400 行，并提示下一段从哪一行继续 |
| 工具结果落盘 | 单条结果超过 50,000 字符，或同一批可见结果合计超过 200,000 字符 | 对话中保留说明、落盘路径和 2,000 字符预览 |
| 微压缩 | 每一步调用模型前，估算上下文达到窗口的 50%，且可压缩工具结果多于 3 条 | 较早的 `read_file`、`grep_files`、`glob_files`、`list_files`、`run_command`、`web_fetch` 结果变成已清理标记，最近 3 条保留 |
| 完整压缩 | 本轮第一次调用模型前，上下文达到窗口 80% 或 95% | 较早对话收成摘要，最近 8 条原文保留 |

```mermaid
flowchart TD
  beforeModel[准备调用模型] --> microCheck{上下文达到窗口 50%?}
  microCheck -->|是| micro[清理较早可压缩结果 保留最近 3 条]
  microCheck -->|否| fullCheck{本轮第一步且上下文达到 80% 或 95%?}
  micro --> fullCheck
  fullCheck -->|是| fullCompact[摘要压缩并保留最近 8 条]
  fullCheck -->|否| callModel[调用模型]
  fullCompact --> callModel
```

落盘文件保存在 `~/.agentcode/tool-results/`，不写进项目仓库。完整压缩失败时，本轮继续使用压缩前的对话。

产品目标、对标基线和实现顺序见 [产品计划清单](product-plan.md)。设计规范见 [design-standards.md](design-standards.md)。第一期产品设计见 [phase1-design.md](phase1-design.md)，技术设计见 [phase1-technical-design.md](phase1-technical-design.md)。

## 数据位置

- 会话：`~/.agentcode/projects/`
- 用户记忆：`~/.agentcode/memory/`
- 项目评估：`<project>/.agentcode/evaluation/`
- 项目经验：`<project>/.agentcode/bullets/`
- 权限配置：`~/.agentcode/permissions.json`

## 项目结构

```text
src/main/java/com/agentcode/
  core/           AgentLoop 和核心消息类型
  model/          模型适配器
  tool/           工具接口和注册表
  tui/            全屏终端界面
  web/            Web API 与静态资源服务
  reflection/     Reflexion 自反思
  curator/        ACE Bullet 经验合并
  git/            Git 检查点与 Worktree
  memory/         持久化记忆
  instructions/   多级指令加载
```
