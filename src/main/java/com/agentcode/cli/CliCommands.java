package com.agentcode.cli;

import com.agentcode.command.ModeCommands;
import com.agentcode.command.SlashCommandCatalog;
import com.agentcode.command.SlashCommandHandlers;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.context.CompactService;
import com.agentcode.context.TokenEstimator;
import com.agentcode.core.ChatMessage;
import com.agentcode.manage.ManagementStore;
import com.agentcode.mcp.McpMergeResult;
import com.agentcode.mcp.McpServerStatus;
import com.agentcode.mcp.McpService;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.model.ModelAdapter;
import com.agentcode.session.SessionStore;
import com.agentcode.skills.SkillService;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 针对当前会话分发 CLI 斜杠命令。
 *
 * <p>帮助文本来自 {@link SlashCommandCatalog}，共用命令处理来自 {@link SlashCommandHandlers}。
 * 本类只负责把结果写到标准输出。
 */
final class CliCommands {
  enum Result { EXIT, HANDLED, NOT_COMMAND }

  /** 命令结果。{@code updatedConfig} 非空表示入口需要按新配置重建循环。 */
  record Outcome(Result result, RuntimeConfig updatedConfig) {
    static Outcome of(Result result) {
      return new Outcome(result, null);
    }
  }

  private CliCommands() {
  }

  /**
   * 处理一行 CLI 输入。
   *
   * @return {@link Result#EXIT} 表示退出循环；{@link Result#HANDLED} 表示这是命令；
   *     {@link Result#NOT_COMMAND} 表示应把文本交给模型
   */
  static Result execute(
      String input,
      CliSession session,
      ToolRegistry tools,
      ModelAdapter model,
      RuntimeConfig runtime,
      Path projectCwd
  ) throws Exception {
    return execute(input, session, tools, model, runtime, projectCwd, null);
  }

  static Result execute(
      String input,
      CliSession session,
      ToolRegistry tools,
      ModelAdapter model,
      RuntimeConfig runtime,
      Path projectCwd,
      SessionMcpCatalog catalog
  ) throws Exception {
    return executeWithConfig(input, session, tools, model, runtime, projectCwd, catalog).result();
  }

  static Outcome executeWithConfig(
      String input,
      CliSession session,
      ToolRegistry tools,
      ModelAdapter model,
      RuntimeConfig runtime,
      Path projectCwd,
      SessionMcpCatalog catalog
  ) throws Exception {
    if ("/exit".equals(input)) return Outcome.of(Result.EXIT);
    if ("/help".equals(input)) {
      System.out.println(SlashCommandCatalog.cliHelpText());
      return Outcome.of(Result.HANDLED);
    }
    if ("/experience".equals(input)) {
      System.out.println(session.experience == null
          ? "还没有可查看的记录。请先完成一轮任务。"
          : session.experience.view(false));
      return Outcome.of(Result.HANDLED);
    }
    if ("/tools".equals(input)) {
      tools.list().forEach(tool -> System.out.println(tool.name() + ": " + tool.description()));
      if (catalog != null) {
        catalog.toolsFor(session.workspace).forEach(tool ->
            System.out.println(tool.name() + ": " + tool.description()));
      }
      return Outcome.of(Result.HANDLED);
    }
    if ("/skills".equals(input)) {
      printSkills(session.workspace);
      return Outcome.of(Result.HANDLED);
    }
    if ("/sessions".equals(input)) {
      printSessions(session.sessions);
      return Outcome.of(Result.HANDLED);
    }
    if ("/projects".equals(input)) {
      printProjects();
      return Outcome.of(Result.HANDLED);
    }
    if ("/mcp".equals(input)) {
      printMcp(session.workspace, catalog);
      return Outcome.of(Result.HANDLED);
    }
    if (input.equals("/memory") || input.startsWith("/memory ")) {
      System.out.println(SlashCommandHandlers.runMemory(
          input, tools, new ToolContext(session.workspace, session.permissions)));
      return Outcome.of(Result.HANDLED);
    }
    if ("/model".equals(input)) {
      System.out.println(com.agentcode.config.ModelDisplay.modelName(runtime, session.mockFlag));
      return Outcome.of(Result.HANDLED);
    }
    if (com.agentcode.command.EffortCommands.isEffortCommand(input)) {
      var effortResult = com.agentcode.command.EffortCommands.handle(input, runtime);
      System.out.println(effortResult.message());
      return new Outcome(Result.HANDLED, effortResult.updatedConfig());
    }
    if (com.agentcode.command.ProtocolCommands.isProtocolCommand(input)) {
      var protocolResult = com.agentcode.command.ProtocolCommands.handle(input, runtime);
      System.out.println(protocolResult.message());
      return new Outcome(Result.HANDLED, protocolResult.updatedConfig());
    }
    if (input.startsWith("/model ")) {
      String name = input.substring("/model ".length()).trim();
      if (name.isBlank()) {
        System.out.println("Usage: /model <name>");
        return Outcome.of(Result.HANDLED);
      }
      RuntimeConfig updated = runtime.withModel(name);
      System.out.println("Switched model to " + com.agentcode.config.ModelDisplay.modelName(updated, session.mockFlag));
      return new Outcome(Result.HANDLED, updated);
    }
    if (input.startsWith("/todo")) {
      System.out.println(SlashCommandHandlers.runTodo(input, session.workspace));
      return Outcome.of(Result.HANDLED);
    }
    if ("/status".equals(input)) {
      var stats = TokenEstimator.compute(session.messages, 200_000);
      int toolCount = tools.list().size() + (catalog == null ? 0 : catalog.toolsFor(session.workspace).size());
      System.out.println("cwd=" + session.workspace + ", session=" + session.sessionId + ", tools=" + toolCount
          + ", mode=" + session.mode.current().label()
          + ", model=" + com.agentcode.config.ModelDisplay.modelName(runtime, session.mockFlag)
          + ", protocol=" + com.agentcode.config.ModelDisplay.protocolName(runtime, session.mockFlag)
          + ", sandbox=" + com.agentcode.sandbox.SandboxLabels.current()
          + ", ctx=" + stats.estimatedTokens() + " est tokens, level=" + stats.warningLevel()
          + ", effort=" + (runtime == null ? "default" : runtime.reasoningEffort().protocolValue())
          + deliveryStatus(session));
      String recent = session.turnMetrics == null ? "" : session.turnMetrics.statusLine();
      if (!recent.isEmpty()) System.out.println(recent);
      return Outcome.of(Result.HANDLED);
    }
    if ("/roles".equals(input)) {
      System.out.println(session.roleModels == null
          ? "探索、设计、实现、评审均使用当前会话模型。"
          : session.roleModels.rolesSummary());
      return Outcome.of(Result.HANDLED);
    }
    if ("/deliver".equals(input) || "/deliver stop".equals(input) || input.startsWith("/deliver ")) {
      if ("/deliver".equals(input)) {
        System.out.println("请给出本次交付目标。用法：/deliver <目标>");
        return Outcome.of(Result.HANDLED);
      }
      return Outcome.of(Result.NOT_COMMAND);
    }
    if (ModeCommands.isModeCommand(input)) {
      String before = session.mode.current().name();
      System.out.println(ModeCommands.handle(input, session.mode));
      if (!before.equals(session.mode.current().name())) session.persistMode();
      return Outcome.of(Result.HANDLED);
    }
    if ("/worktrees".equals(input)) {
      printWorktrees(projectCwd);
      return Outcome.of(Result.HANDLED);
    }
    if ("/compact".equals(input)) {
      compact(session, session.workspace, model);
      return Outcome.of(Result.HANDLED);
    }
    if ("/new".equals(input)) {
      startNewSession(session, session.workspace);
      return Outcome.of(Result.HANDLED);
    }
    if (input.startsWith("/resume ")) {
      resumeSession(session, session.workspace, input.substring("/resume ".length()).trim());
      return Outcome.of(Result.HANDLED);
    }
    if ("/fork".equals(input)) {
      forkSession(session);
      return Outcome.of(Result.HANDLED);
    }
    if (input.startsWith("/rename ")) {
      renameSession(session, input.substring("/rename ".length()).trim());
      return Outcome.of(Result.HANDLED);
    }
    if ("/config-paths".equals(input)) {
      System.out.println("home=" + RuntimeConfig.homeDir());
      return Outcome.of(Result.HANDLED);
    }
    if ("/permissions".equals(input)) {
      System.out.println(session.permissions.describePermissions());
      System.out.println("mode=" + session.mode.current().label());
      return Outcome.of(Result.HANDLED);
    }
    return Outcome.of(Result.NOT_COMMAND);
  }

  private static void printSkills(Path cwd) {
    var skills = new SkillService(cwd).discover();
    if (skills.isEmpty()) {
      System.out.println("(none)");
      return;
    }
    skills.forEach(skill -> System.out.println(skill.name() + ": " + skill.skillFile()));
  }

  private static void printSessions(SessionStore sessions) {
    try {
      var summaries = sessions.list();
      if (summaries.isEmpty()) {
        System.out.println("(none)");
        return;
      }
      summaries.forEach(summary ->
          System.out.println(summary.id() + "  " + summary.title() + "  " + summary.updatedAt()));
    } catch (Exception error) {
      System.out.println("Warning: could not list sessions: " + error.getMessage());
    }
  }

  private static void printProjects() {
    try {
      var projects = SessionStore.listAllProjects();
      if (projects.isEmpty()) {
        System.out.println("(none)");
        return;
      }
      projects.forEach(project ->
          System.out.println(project.cwd() + "  sessions=" + project.sessionCount()
              + "  updated=" + project.latestUpdatedAt()));
    } catch (Exception error) {
      System.out.println("Warning: could not list projects: " + error.getMessage());
    }
  }

  private static void printMcp(Path cwd, SessionMcpCatalog catalog) throws Exception {
    var store = new ManagementStore();
    System.out.println(store.listObject(store.readMcp()));
    McpMergeResult status = catalog == null ? new McpService(store, cwd).status() : catalog.statusFor(cwd);
    for (String error : status.errors()) System.out.println("error: " + error);
    if (status.servers().isEmpty() && status.errors().isEmpty()) return;
    System.out.println("servers:");
    for (McpServerStatus server : status.statuses()) {
      System.out.println(server.name() + " [" + server.source() + "] "
          + (server.ok() ? "ok" : "error")
          + (server.error().isBlank() ? "" : " " + server.error()));
    }
  }

  private static void printWorktrees(Path cwd) {
    System.out.println(SlashCommandHandlers.worktreesText(cwd));
  }

  private static void compact(CliSession session, Path cwd, ModelAdapter model) {
    int before = session.messages.size();
    var result = CompactService.compactWithStats(session.messages, 8, 200_000, cwd, model);
    session.messages = new ArrayList<>(result.messages());
    session.appendManualCompact(result);
    System.out.println("Compacted messages: " + before + " -> " + session.messages.size());
  }

  private static void startNewSession(CliSession session, Path cwd) {
    session.sessionId = UUID.randomUUID().toString().substring(0, 8);
    session.messages = new ArrayList<>();
    session.messages.add(new ChatMessage.SystemMessage(session.promptFor(cwd)));
    session.savedCount = 1;
    session.pendingUnsavedBeforeTurn = 0;
    session.mode.restore(com.agentcode.mode.AgentMode.ASK, com.agentcode.mode.AgentMode.ASK);
    session.resetNetworkGrants();
    session.startFreshStrategy();
    session.rewriteSystemPrompt();
    System.out.println("Started session " + session.sessionId);
  }

  private static void resumeSession(CliSession session, Path cwd, String target) throws Exception {
    Path targetWorkspace = session.resolveSessionWorkspace(target);
    if (!targetWorkspace.equals(session.workspace)) {
      System.out.println("This session uses a different worktree. Restart with --resume " + target
          + " so permissions and tools are rebound safely.");
      return;
    }
    List<ChatMessage> loaded = session.sessions.load(target);
    if (loaded.isEmpty()) {
      System.out.println("找不到要恢复的会话：" + target + "。会话现在保存在 ~/.agentcode。");
      return;
    }
    session.sessionId = target;
    session.messages = new ArrayList<>();
    session.messages.add(new ChatMessage.SystemMessage(session.promptFor(cwd)));
    session.messages.addAll(loaded);
    session.savedCount = session.messages.size();
    session.pendingUnsavedBeforeTurn = 0;
    session.restoreMode();
    session.resetNetworkGrants();
    session.bindStrategyForCurrentSession();
    session.rewriteSystemPrompt();
    if (session.strategy != null && !session.strategy.noticeForIdle().isBlank()) {
      System.out.println(session.strategy.noticeForIdle().display());
    }
    System.out.println("Resumed session " + session.sessionId + " with " + loaded.size() + " messages.");
  }

  private static void forkSession(CliSession session) throws Exception {
    String parentId = session.sessionId;
    session.persistMode();
    session.sessionId = UUID.randomUUID().toString().substring(0, 8);
    session.sessions.createFork(session.sessionId, parentId, session.messages.size(), parentId + "_fork",
        session.messages, 1);
    session.restoreMode();
    session.restoreDelivery();
    session.resetNetworkGrants();
    session.startFreshStrategy();
    session.rewriteSystemPrompt();
    session.savedCount = session.messages.size();
    System.out.println("Forked current transcript into session " + session.sessionId);
  }

  private static String deliveryStatus(CliSession session) {
    if (session.delivery == null) return "";
    var snapshot = session.delivery.snapshot();
    String roles = session.roleModels == null ? "" : "，" + session.roleModels.rolesSummary().replace('\n', ' ');
    if (!snapshot.active() && !snapshot.awaitingPathChoice()) return roles;
    return "，交付=" + snapshot.taskShortName() + "/" + snapshot.stage().label()
        + "/" + snapshot.docStatus().label() + roles;
  }

  private static void renameSession(CliSession session, String title) {
    if (title.isBlank()) {
      System.out.println("Usage: /rename <name>");
      return;
    }
    if (session.rename(title)) {
      System.out.println("Renamed session " + session.sessionId + " to " + title);
    }
  }

}
