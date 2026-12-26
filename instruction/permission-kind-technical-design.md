# 权限种类技术设计方案

| 项 | 内容 |
| --- | --- |
| 文档状态 | 已归并到第三期技术设计，不再单独确认 |
| 版本 | 0.1 |
| 日期 | 2026-12-25 |
| 对应产品设计 | [phase3-design.md](phase3-design.md) 中的 P3-05 |
| 对应计划条目 | P3-05 权限种类 |
| 适用范围 | AgentCode Java 运行时：CLI、TUI、Web |
| 读者 | 实现、评审、测试 |

本文已归并到第三期技术设计。实现以 [phase3-technical-design.md](phase3-technical-design.md) 为准。

## 1. 背景与目标

`PermissionRequest.kind` 现在是 `String`。生产代码只写入 `"edit"` 和 `"command"`，但 CLI、Console、Web 和前端都靠字符串比较分支。种类写错时，编译器无法发现，调用方会把未知值当成命令处理。

技术目标：

1. 在 `permissions` 包新增 `PermissionKind`，只包含 `EDIT` 和 `COMMAND`。
2. `PermissionRequest` 的规范字段改为 `PermissionKind`。
3. 领域代码用枚举比较，不再 `"edit".equals(request.kind())`。
4. Web JSON 的 `kind` 继续输出 `edit` / `command`。
5. 保留接收协议字符串的旧构造，避免测试和旧调用方一次性全部改签名。
6. 无法识别的种类失败关闭。

非目标：todo 状态、会话事件、Anthropic 流字段、HTTP 路由、命令名常量、第三种权限种类、改审批文案。

## 2. 设计约束

1. 复用现有分层。`PermissionKind` 放在 `permissions`，不新建包。
2. 核心规则留在权限领域。三端只根据种类展示文案和选项。
3. 对外协议字符串停在 Adapter 边界。Web 出口调用 `wireName()`。
4. 旧公共构造器保留。新代码优先传 `PermissionKind`。
5. 缺省失败关闭：未知种类不得当成 `EDIT`。
6. 测试通过公共接口验证行为。
7. 注释一律中文。类型名、方法名和对外协议保持原样。
8. 实现完成并确认后，把“领域封闭判别值用枚举，协议字符串停在边界”补进 `design-standards.md`。

### 2.1 命名约定

沿用现有约定。本期新增：

| 类别 | 约定 | 示例 |
| --- | --- | --- |
| 种类枚举 | 英文稳定值 | `EDIT`、`COMMAND` |
| 对外协议名 | 小写短名，与现网 JSON 一致 | `edit`、`command` |
| 解析方法 | `fromWireName` | 无法识别返回 `null` |
| 禁止 | 全局 `Constants` 类堆字符串 | 不新增 `PermissionKinds.EDIT = "edit"` 作为正式模型 |

### 2.2 与现有实现的差距

| 点 | 现状 | 本期动作 |
| --- | --- | --- |
| 请求模型 | `PermissionRequest(String kind, ...)` | 规范字段改为 `PermissionKind` |
| 创建点 | `PermissionManager` 写 `"edit"`；`PermissionPromptCommandApproval` 写 `"command"` | 改为 `PermissionKind.EDIT` / `COMMAND` |
| CLI / Console | `"edit".equals(request.kind())` | `request.kind() == PermissionKind.EDIT` |
| Web 自动策略和校验 | 同样比较字符串 | 改为枚举比较 |
| Web JSON | `.put("kind", approval.request().kind())` | `.put("kind", approval.request().kind().wireName())` |
| 前端 | `approval.kind==='edit'` | 不改。继续比较协议字符串 |
| 测试 | `new PermissionRequest("edit", ...)` | 旧构造仍可用；新测试优先传枚举 |

## 3. 总体结构

```mermaid
flowchart LR
  subgraph domain [permissions]
    Kind[PermissionKind]
    Req[PermissionRequest]
    PM[PermissionManager]
    Compat[PermissionPromptCommandApproval]
    Kind --> Req
    PM -->|EDIT| Req
    Compat -->|COMMAND| Req
  end

  subgraph adapters [交互 Adapter]
    CLI[CliPermissionPrompt]
    Console[ConsolePermissionPrompt]
    Broker[WebPermissionBroker]
    Server[AgentCodeWebServer]
  end

  Req --> CLI
  Req --> Console
  Req --> Broker
  Broker --> Server
  Server -->|kind 仍为 edit 或 command| Front[app.js]
```

种类只在领域内用枚举流动。字符串只出现在两处：旧构造入参，以及 Web JSON 出参。

## 4. 接口

### 4.1 `PermissionKind`

```java
public enum PermissionKind {
  EDIT("edit"),
  COMMAND("command");

  public String wireName();
  public static PermissionKind fromWireName(String raw);
}
```

约定：

1. `wireName()` 返回现网协议值，供 Web JSON 使用。
2. `fromWireName` 去掉首尾空白后精确匹配 `edit` / `command`。大小写不折叠，避免把未知值悄悄收进来。
3. `raw` 为 `null`、空白或无法识别时返回 `null`。

不在枚举上放界面中文名。CLI / TUI / Web 文案继续由各端 Adapter 决定。

### 4.2 `PermissionRequest`

规范构造：

```java
public record PermissionRequest(
    PermissionKind kind,
    String summary,
    String scope,
    List<PermissionDecision> choices) {

  public PermissionRequest {
    if (kind == null) {
      throw new IllegalArgumentException("权限请求种类不能为空");
    }
  }

  /** 兼容旧调用方传入的协议字符串。无法识别时失败关闭。 */
  public PermissionRequest(String kind, String summary, String scope, List<PermissionDecision> choices) {
    this(requireKind(kind), summary, scope, choices);
  }
}
```

`requireKind` 在 `fromWireName` 得到 `null` 时抛出 `IllegalArgumentException`。生产创建点不走这条路径。

`kind()` 的返回类型从 `String` 变为 `PermissionKind`。这是本期唯一需要同步的公共签名变化。仓库内调用方一并改完。

不新增 `isEdit()`。调用方直接写 `request.kind() == PermissionKind.EDIT`。

## 5. 数据链路

```mermaid
sequenceDiagram
  participant Tool as 写文件或命令工具
  participant PM as PermissionManager
  participant Req as PermissionRequest
  participant Prompt as PermissionPrompt
  participant Web as AgentCodeWebServer
  participant UI as app.js

  Tool->>PM: checkWrite 或 authorizeCommand
  PM->>Req: kind = EDIT 或 COMMAND
  Req->>Prompt: askDetailed
  alt CLI 或 Console
    Prompt->>Prompt: kind == EDIT 则用改文件选项
  else Web
    Prompt->>Web: PendingApproval
    Web->>UI: JSON kind = wireName()
    UI->>UI: kind === edit 则显示改文件标题
  end
```

创建规则：

1. `PermissionManager.checkWrite` 创建 `EDIT`。
2. `PermissionPromptCommandApproval` 创建 `COMMAND`。生产命令审批已走 `CommandApprovalPrompt`，这条兼容路径仍要改，避免旧测试和仅注入 `PermissionPrompt` 的调用方继续写裸字符串。
3. 其他代码不得再构造第三种 `kind` 字符串。

读取规则：

1. 是否展示“本轮允许编辑所有文件”，看 `kind == EDIT`。
2. `ALLOW_ALL_TURN` 是否接受：保持现逻辑。`kind == EDIT` 时接受；否则必须落在 `choices` 里。
3. Web `AutoPolicy.EDITS` 只对 `EDIT` 自动放行。
4. Web `AutoPolicy.ALL` 对 `EDIT` 回 `ALLOW_ALL_TURN`，对 `COMMAND` 回 `ALLOW_TURN`。
5. 无控制台时，`EDIT` 允许一次，`COMMAND` 拒绝一次。

## 6. 失败策略

| 失败 | 谁发现 | 调用方看到什么 | 本轮是否继续 |
| --- | --- | --- | --- |
| 规范构造传入 `null` 种类 | `PermissionRequest` 紧凑构造 | `IllegalArgumentException` | 该次授权失败，不询问用户 |
| 旧构造传入未知字符串 | `PermissionRequest` 兼容构造 | `IllegalArgumentException` | 同上 |
| `fromWireName` 无法识别 | 解析方法本身 | 返回 `null`，由构造器转成异常 | 不进入审批界面 |
| Web 收到 `ALLOW_ALL_TURN` 但种类是 `COMMAND` 且 choices 不含该项 | `WebPermissionBroker.validate` | 现有“当前请求不支持该审批决定” | 审批保持 pending |
| 无交互且种类为 `COMMAND` | `ConsolePermissionPrompt` | `DENY_ONCE` | 命令不执行 |

未知种类不得回退成命令审批，也不得按文件修改自动放行。构造阶段直接失败，比弹出错误界面更早关闭。

## 7. 调用方影响

| 调用方 | 影响 | 处理 |
| --- | --- | --- |
| `PermissionManager` | 创建请求 | 改传 `PermissionKind.EDIT` |
| `PermissionPromptCommandApproval` | 创建请求 | 改传 `PermissionKind.COMMAND` |
| `ConsolePermissionPrompt` | 读 `kind` | 枚举比较 |
| `CliPermissionPrompt` | 读 `kind` | 枚举比较 |
| `WebPermissionBroker` | 自动策略和校验 | 枚举比较 |
| `AgentCodeWebServer.permissionJson` | 输出 JSON | 写 `wireName()`，字段名和取值不变 |
| `TuiApp` / `TuiRenderer` | 只传递 `PermissionRequest`，按 `choices` 渲染 | 不读 `kind`，无需改分支 |
| `app.js` | 读 JSON `kind` | 不改 |
| `WebPermissionBrokerTest` | 旧构造 `"edit"` | 可继续用旧构造，或改传枚举 |
| 其他测试 | 若读取 `request.kind()` 当字符串 | 改为枚举或 `wireName()` |

`PermissionPrompt` 接口签名不变。

## 8. 测试方案

新增 `PermissionKindTest`：

1. `edit` / `command` 能解析，且 `wireName()` 回到原字符串。
2. `null`、空白、`EDIT`、`edti` 返回 `null`。

新增或扩展 `PermissionRequest` 测试：

1. 规范构造保存 `PermissionKind.EDIT`。
2. 旧构造 `"edit"` 得到 `EDIT`。
3. 旧构造 `"unknown"` 抛出 `IllegalArgumentException`。
4. 规范构造传入 `null` 抛出 `IllegalArgumentException`。

回归：

1. `WebPermissionBrokerTest`：编辑自动策略、拒绝不启用自动策略、不支持的决定。
2. `AgentCodeWebServerReviewTest`：改文件仍先出审批再出 Diff。补一条断言：pending approval 的 `kind` 为 `edit`。
3. 如有命令审批的 Web 状态测试，断言 `kind` 为 `command`。
4. 全量 `mvn test`。

无交互缺省策略目前没有独立单测。本期至少用 `ConsolePermissionPrompt` 的现有行为做回归；若补测，覆盖 `EDIT` 允许一次、`COMMAND` 拒绝一次。

## 9. 实现顺序

1. 新增 `PermissionKind` 和对应测试。
2. 改 `PermissionRequest`，保留旧构造。
3. 改创建点和 CLI / Console / Web 读取点。
4. 改 Web JSON 出口。
5. 更新测试并跑全量 `mvn test`。
6. 把枚举与协议边界条款补进 `design-standards.md` 和维护记录。

确认本文前不得改 `src`。

## 10. 参考

- [设计规范](design-standards.md)
- [权限种类产品设计方案](permission-kind-design.md)
- [第二期技术设计方案](phase2-technical-design.md)
- `src/main/java/com/agentcode/permissions/PermissionRequest.java`
- `src/main/java/com/agentcode/permissions/PermissionManager.java`
- `src/main/java/com/agentcode/web/WebPermissionBroker.java`
- `src/main/java/com/agentcode/mode/AgentMode.java`

## 11. 维护记录

- 2026-12-25：建立草案 0.1。权限种类改为 `PermissionKind`，Web JSON 仍输出 `edit` / `command`。
- 2026-12-25：对应产品内容归并到第三期。本文不再单独确认，第三期技术设计编写时吸收本文接口和失败策略。
- 2026-12-25：第三期技术设计草案已吸收本文。本文不再作为确认入口。
- 2026-12-25：第三期实现完成后，枚举与协议边界条款已写入 `design-standards.md`。
