package com.agentcode.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.ChatMessage;
import com.agentcode.fs.WorkspaceRelativePath;
import com.agentcode.hooks.HookService;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.ToolAccessPolicy;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.GrepFilesTool;
import com.agentcode.tools.ReadFileTool;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 跑一轮只读探索子循环，并把摘要和引用路径交回主会话。
 *
 * <p>不转发子任务的逐条工具结果。失败时返回原因，由主循环继续。
 */
public final class SubagentRunner {
  private static final String SYSTEM_PROMPT = """
      你是只读探索助手。只使用只读工具查找信息，结束时给出摘要和引用路径。
      不要改文件，不要提问，不要跑命令，不要再发起探索。
      摘要用纯文字，不画图；可使用带上下文的检索（withContext=true）。
      """;

  private volatile ModelAdapter model;
  private int maxSteps;
  private final ToolRegistry tools;

  public SubagentRunner(ModelAdapter model, int maxSteps) {
    this(model, maxSteps, subagentTools(DefaultTools.create()));
  }

  public SubagentRunner(ModelAdapter model, int maxSteps, ToolRegistry tools) {
    this.model = model;
    this.maxSteps = maxSteps <= 0 ? 8 : maxSteps;
    this.tools = tools == null ? subagentTools(DefaultTools.create()) : tools;
  }

  public void setMaxSteps(int maxSteps) {
    if (maxSteps > 0) this.maxSteps = maxSteps;
  }

  /** 界面切换模型后，探索子循环必须改用新适配器。 */
  public void setModel(ModelAdapter model) {
    if (model != null) this.model = model;
  }

  /** 子任务可见工具：只读集合去掉提问、计划和探索本身。 */
  public static ToolRegistry subagentTools(ToolRegistry source) {
    List<ToolDefinition> visible = new ArrayList<>();
    ToolRegistry resolved = source == null ? DefaultTools.create() : source;
    for (ToolDefinition tool : resolved.list()) {
      if (allowedInSubagent(tool.name())) visible.add(tool);
    }
    return new ToolRegistry(visible);
  }

  public static boolean allowedInSubagent(String toolName) {
    if (toolName == null || toolName.isBlank()) return false;
    if (toolName.startsWith("mcp_")) return false;
    if ("ask_user".equals(toolName) || "present_plan".equals(toolName) || "explore".equals(toolName)) {
      return false;
    }
    return ToolAccessPolicy.allows(AgentMode.READONLY, toolName);
  }

  /**
   * 在父上下文的执行工作区里跑探索。钩子服务与主循环共用同一份。
   */
  public String run(String goal, String scope, ToolContext parentContext, HookService hookService) {
    return run(goal, scope, parentContext, hookService, 0);
  }

  /**
   * 在父上下文的执行工作区里跑探索。钩子服务与主循环共用同一份。
   * {@code maxStepsOverride} 大于 0 时使用本次调用的步数，不改写共享运行器。
   */
  public String run(String goal, String scope, ToolContext parentContext, HookService hookService,
      int maxStepsOverride) {
    if (goal == null || goal.isBlank()) return "探索失败：缺少探索目标";
    if (parentContext == null || parentContext.cwd() == null) return "探索失败：缺少执行工作区";
    try {
      ToolContext childContext = childContext(parentContext);
      PathCollector collector = new PathCollector(parentContext.cwd());
      collector.scope = parentContext.turnCallScope();
      int steps = maxStepsOverride > 0 ? maxStepsOverride : maxSteps;
      AgentLoop loop = new AgentLoop(model, tools, childContext, steps, collector, 200_000);
      loop.setEvidenceCheckEnabled(false);
      loop.setNestedCallScope(parentContext.turnCallScope());
      if (hookService != null) {
        loop.setHookService(hookService);
        loop.setRunStopHook(false);
      }
      loop.setMediaAttachmentResolver(new com.agentcode.tools.MediaAttachmentResolver());
      String task = scope == null || scope.isBlank()
          ? "探索目标：" + goal
          : "探索目标：" + goal + "\n范围：" + scope;
      List<ChatMessage> messages = loop.runTurn(List.of(
          new ChatMessage.SystemMessage(SYSTEM_PROMPT),
          new ChatMessage.UserMessage(task)));
      String summary = lastAssistant(messages);
      if (summary.isBlank()) summary = "探索结束，但没有给出摘要。";
      return formatResult(summary, collector.paths(), collector.readPaths());
    } catch (Exception error) {
      return "探索失败：" + (error.getMessage() == null ? error.toString() : error.getMessage());
    }
  }

  private static ToolContext childContext(ToolContext parent) {
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.READONLY);
    PermissionManager parentPermissions = parent.permissions();
    PermissionManager permissions = parentPermissions == null
        ? new PermissionManager(parent.cwd())
        : parentPermissions.rebind(parent.cwd(), request -> PermissionDecision.DENY_ONCE, mode);
    mode.bindPermissions(permissions);
    return new ToolContext(parent.cwd(), permissions)
        .withModeController(mode)
        .withPathRuleService(parent.pathRuleService())
        .withHeadless(true)
        .withHookService(parent.hookService())
        .withSupportsImages(parent.supportsImages())
        .withMaxSteps(parent.maxSteps())
        .withDeliveryController(parent.deliveryController())
        .withTurnCallScope(parent.turnCallScope());
  }

  private static String lastAssistant(List<ChatMessage> messages) {
    return messages.stream()
        .filter(ChatMessage.AssistantMessage.class::isInstance)
        .map(ChatMessage.AssistantMessage.class::cast)
        .map(ChatMessage.AssistantMessage::content)
        .filter(content -> content != null && !content.isBlank())
        .reduce((first, second) -> second)
        .orElse("");
  }

  static String formatResult(String summary, List<String> paths) {
    return formatResult(summary, paths, List.of());
  }

  static String formatResult(String summary, List<String> paths, List<String> readPaths) {
    StringBuilder out = new StringBuilder();
    out.append("摘要：").append(summary == null ? "" : summary.trim());
    out.append("\n引用路径：");
    if (paths == null || paths.isEmpty()) {
      out.append("无");
    } else {
      for (String path : paths) {
        out.append("\n- ").append(path);
      }
    }
    out.append("\n已读路径：");
    if (readPaths == null || readPaths.isEmpty()) {
      out.append("无");
    } else {
      for (String path : readPaths) {
        out.append("\n- ").append(path);
      }
    }
    return out.toString();
  }

  /** 从子任务成功的读取和搜索里收集路径，不把全文结果带回主会话。 */
  private static final class PathCollector implements AgentLoopListener {
    private final Set<String> paths = new LinkedHashSet<>();
    private final Set<String> readPaths = new LinkedHashSet<>();
    private final Path cwd;
    private JsonNode lastInput;
    private com.agentcode.tool.TurnCallScope scope;

    @Override
    public void onContextRead(List<String> contextPaths) {
      for (String raw : contextPaths) {
        String path = collect(raw);
        if (!path.isEmpty()) readPaths.add(path);
      }
    }

    @Override
    public void onModelNotice(String content) {
      if (scope != null) scope.notice(content);
    }

    PathCollector(Path cwd) {
      this.cwd = cwd;
    }

    @Override
    public void onToolStart(String toolName, JsonNode input) {
      this.lastInput = input;
    }

    /** 交回主会话的路径统一为工作区相对路径，工作区外的丢弃。 */
    private String collect(String raw) {
      String path = WorkspaceRelativePath.normalize(cwd, raw);
      if (!path.isEmpty()) paths.add(path);
      return path;
    }

    @Override
    public void onToolResult(String toolName, String output, boolean isError) {
      if (isError || output == null || output.isBlank()) return;
      if ("read_file".equals(toolName) && lastInput != null) {
        String path = collect(ReadFileTool.requestedPath(lastInput));
        if (!path.isEmpty()) readPaths.add(path);
        return;
      }
      if ("grep_files".equals(toolName)) {
        GrepFilesTool.hitPaths(output).forEach(this::collect);
        return;
      }
      if ("glob_files".equals(toolName) || "list_files".equals(toolName)) {
        if (output.startsWith("没有匹配")) return;
        // 这两个工具的输出相对各自的查找目录，先补回目录前缀。
        String base = WorkspaceRelativePath.normalize(cwd,
            lastInput == null ? "" : lastInput.path("path").asText(""));
        for (String line : output.split("\n")) {
          String trimmed = line.trim();
          if (trimmed.isBlank() || trimmed.startsWith("[")) continue;
          String path = WorkspaceRelativePath.normalize(cwd, base.isEmpty() ? trimmed : base + "/" + trimmed);
          if (!path.isEmpty()) paths.add(trimmed.endsWith("/") ? path + "/" : path);
        }
        return;
      }
      if ("find_definition".equals(toolName) || "find_references".equals(toolName)
          || "find_implementations".equals(toolName)) {
        Set<String> found = new LinkedHashSet<>();
        collectQueryPaths(output, found);
        found.forEach(this::collect);
      }
    }

    List<String> paths() {
      return List.copyOf(paths);
    }

    List<String> readPaths() {
      return List.copyOf(readPaths);
    }

    /** 从查询结果行里抽出相对路径。没有路径的说明行跳过。 */
    private static void collectQueryPaths(String output, Set<String> paths) {
      for (String line : output.split("\n")) {
        if (com.agentcode.tools.SearchContextExpander.isContextLine(line)) continue;
        String trimmed = line.trim();
        if (trimmed.isBlank() || trimmed.startsWith("没有找到") || trimmed.startsWith("同名")
            || trimmed.startsWith("已截断") || trimmed.startsWith("情报") || trimmed.startsWith("当前语言")
            || trimmed.startsWith("已有定位")) {
          continue;
        }
        String path = pathFromQueryLine(trimmed);
        if (path != null && !path.isBlank()) paths.add(path);
      }
    }

    private static String pathFromQueryLine(String line) {
      int firstColon = line.indexOf(':');
      if (firstColon <= 0) return null;
      String head = line.substring(0, firstColon).trim();
      int space = head.lastIndexOf(' ');
      String candidate = space >= 0 ? head.substring(space + 1) : head;
      if (candidate.contains("/") || candidate.contains(".")) {
        return candidate.replace('\\', '/');
      }
      return null;
    }
  }
}
