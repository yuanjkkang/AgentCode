package com.agentcode.cli;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.context.CompactService;
import com.agentcode.context.RepoMapService;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.ChatMessage;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.evaluation.SessionStrategyState;
import com.agentcode.evaluation.SessionStrategyStore;
import com.agentcode.evaluation.StrategySnapshot;
import com.agentcode.reflection.ExperienceChainStore;
import com.agentcode.reflection.ExperienceRecorder;
import com.agentcode.instructions.InstructionLoader;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.mode.ModeController;
import com.agentcode.model.ModelAdapter;
import com.agentcode.model.ModelAdapterFactory;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.SessionNetworkGrants;
import com.agentcode.session.SessionStore;
import com.agentcode.session.SessionWorkspace;
import com.agentcode.tool.SessionEditTracker;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 可变的 CLI 会话：会话记录、持久化、工作区绑定和压缩。
 *
 * <p>项目目录保持不变。恢复会话时可能绑定到已登记的 Git worktree，
 * 使用前会先经 {@link CanonicalPath} 解析。
 */
final class CliSession {
  final SessionStore sessions;
  final Path projectCwd;
  Path workspace;
  PermissionManager permissions;
  final ModeController mode;
  AgentLoop loop;
  CliTurnExecutor turns;
  CliPermissionPrompt permissionPrompt;
  ConsoleFileReviewPrompt fileReviewPrompt;
  ConsolePlanConfirmPrompt planConfirmPrompt;
  ConsoleDeliveryConfirmPrompt deliveryConfirmPrompt;
  com.agentcode.delivery.DeliveryController delivery;
  com.agentcode.model.RoleModelRegistry roleModels;
  com.agentcode.context.ProjectMapService projectMapService;
  ConsoleSecretReadPrompt secretReadPrompt;
  ConsoleCommandApprovalPrompt commandApprovalPrompt;
  ConsoleTurnReviewPrompt turnReviewPrompt;
  final SessionNetworkGrants networkGrants = new SessionNetworkGrants();
  String sessionId;
  int savedCount;
  int pendingUnsavedBeforeTurn;
  List<ChatMessage> messages;
  boolean consoleStreamedThisTurn;
  boolean quiet;
  final SystemPromptAssembler promptAssembler;
  /** 当前配置。{@code /model} 切换后由入口替换，命令循环读这份而不是启动快照。 */
  RuntimeConfig config;
  ModelAdapter model;
  ToolRegistry tools;
  boolean mockFlag;
  int maxSteps;
  GitCheckpointService checkpointService;
  RepoMapService repoMapService;
  com.agentcode.context.SymbolIndexService symbolIndexService;
  SessionMcpCatalog mcpCatalog;
  TestRunStore testRunStore;
  SessionStrategyState strategy;
  SessionEditTracker editTracker;
  com.agentcode.session.EvidenceLedger evidenceLedger;
  com.agentcode.evaluation.TurnMetricsRecorder turnMetrics;
  com.agentcode.config.EffortFallbackState effortFallback = new com.agentcode.config.EffortFallbackState();

  private void bindTurnMetrics() {
    turnMetrics = new com.agentcode.evaluation.TurnMetricsRecorder(new com.agentcode.evaluation.TurnMetricsStore(sessions.sessionDirectory()), sessionId);
    effortFallback = new com.agentcode.config.EffortFallbackState();
    if (loop != null) {
      loop.setTurnMetricsRecorder(turnMetrics);
      if (config != null) loop.setEffortSettings(config.reasoningEffort(), effortFallback);
    }
  }
  ExperienceRecorder experience;

  CliSession(Path projectCwd, PermissionManager permissions, AgentLoop loop) {
    this(projectCwd, permissions, loop, null);
  }

  /** 生产构造收下组装器，因为构造时就会写入初始系统提示。 */
  CliSession(Path projectCwd, PermissionManager permissions, AgentLoop loop,
      SystemPromptAssembler promptAssembler) {
    this.projectCwd = projectCwd;
    this.workspace = projectCwd;
    this.mode = new ModeController();
    this.permissions = permissions.rebind(projectCwd, new com.agentcode.permissions.ConsolePermissionPrompt(),
        this.mode, null, this.networkGrants);
    this.mode.bindPermissions(this.permissions);
    this.loop = loop;
    this.promptAssembler = promptAssembler;
    this.sessions = new SessionStore(projectCwd);
    this.sessionId = UUID.randomUUID().toString().substring(0, 8);
    this.savedCount = 1;
    this.pendingUnsavedBeforeTurn = 0;
    this.messages = new ArrayList<>();
    this.delivery = new com.agentcode.delivery.DeliveryController(projectCwd);
    bindStrategyForCurrentSession();
    this.messages.add(new ChatMessage.SystemMessage(promptFor(projectCwd)));
  }

  void bindStrategyForCurrentSession() {
    strategy = SessionStrategyState.load(new SessionStrategyStore(sessions.sessionDirectory()), sessionId);
    editTracker = SessionEditTracker.load(sessions.sessionDirectory(), sessionId);
    evidenceLedger = com.agentcode.session.EvidenceLedger.load(
        sessions.sessionDirectory(), sessionId, workspace == null ? projectCwd : workspace);
    bindTurnMetrics();
    bindExperienceForCurrentSession();
  }

  void startFreshStrategy() {
    strategy = SessionStrategyState.load(new SessionStrategyStore(sessions.sessionDirectory()), sessionId);
    editTracker = SessionEditTracker.load(sessions.sessionDirectory(), sessionId);
    evidenceLedger = com.agentcode.session.EvidenceLedger.load(
        sessions.sessionDirectory(), sessionId, workspace == null ? projectCwd : workspace);
    bindTurnMetrics();
    bindExperienceForCurrentSession();
  }

  void bindExperienceForCurrentSession() {
    if (quiet) {
      experience = null;
      return;
    }
    experience = new ExperienceRecorder(sessionId, new ExperienceChainStore(sessions.sessionDirectory()));
  }

  void rewriteSystemPrompt() {
    if (messages.isEmpty()) {
      messages.add(new ChatMessage.SystemMessage(promptFor(workspace)));
      return;
    }
    if (messages.getFirst() instanceof ChatMessage.SystemMessage) {
      messages.set(0, new ChatMessage.SystemMessage(promptFor(workspace)));
    }
  }

  void cleanupExpiredSessions() {
    try {
      sessions.cleanupExpiredSessions(Duration.ofDays(30));
    } catch (Exception ignored) {
      // 会话清理是尽力而为，不能阻塞启动。
    }
  }

  void resumeOrFork(String resumeTarget, String forkTarget) throws Exception {
    resumeOrFork(resumeTarget, forkTarget, false);
  }

  /**
   * 恢复或分叉会话。{@code failIfMissing} 为 true 时，找不到会话直接失败，
   * 避免无头任务静默开一个新会话。
   */
  void resumeOrFork(String resumeTarget, String forkTarget, boolean failIfMissing) throws Exception {
    if (forkTarget != null && !forkTarget.isBlank()) {
      List<ChatMessage> loaded = sessions.load(forkTarget.trim());
      if (loaded.isEmpty()) {
        if (failIfMissing) {
          throw new IllegalStateException("找不到要分叉的会话：" + forkTarget.trim() + "。会话现在保存在 ~/.agentcode。");
        }
        say("Session not found or empty: " + forkTarget);
        return;
      }
      String source = forkTarget.trim();
      sessionId = UUID.randomUUID().toString().substring(0, 8);
      messages.addAll(loaded);
      try {
        sessions.appendAgentMode(source, mode.current(), mode.modeBeforePlan());
      } catch (Exception ignored) {
        // 分叉前尽量把源会话模式写进去，失败时子会话按缺省恢复。
      }
      sessions.createFork(sessionId, source, messages.size(), source + "_fork", messages, 1);
      com.agentcode.session.EvidenceLedger.fork(
          sessions.sessionDirectory(), source, sessionId, workspace == null ? projectCwd : workspace);
      restoreMode();
      restoreDelivery();
      resetNetworkGrants();
      startFreshStrategy();
      rewriteSystemPrompt();
      savedCount = messages.size();
      say("Forked session " + source + " into " + sessionId + ".");
      return;
    }
    if (resumeTarget == null) return;
    String target = resolveResumeTarget(resumeTarget);
    if (target == null) {
      if (failIfMissing) {
        throw new IllegalStateException("找不到可恢复的会话。会话现在保存在 ~/.agentcode。");
      }
      say("No saved sessions found.");
      return;
    }
    List<ChatMessage> loaded = sessions.load(target);
    if (loaded.isEmpty()) {
      if (failIfMissing) {
        throw new IllegalStateException("找不到要恢复的会话：" + target + "。会话现在保存在 ~/.agentcode。");
      }
      say("Session not found or empty: " + target);
      return;
    }
    sessionId = target;
    messages.addAll(loaded);
    restoreMode();
    restoreDelivery();
    resetNetworkGrants();
    bindStrategyForCurrentSession();
    rewriteSystemPrompt();
    savedCount = messages.size();
    say("Resumed session " + sessionId + " with " + loaded.size() + " messages.");
  }

  /** 换会话时丢掉上一会话的主机授权，并让当前权限对象继续引用同一份集合。 */
  void resetNetworkGrants() {
    networkGrants.clear();
  }

  void restoreMode() {
    try {
      SessionStore.ModeSnapshot snapshot = sessions.loadMode(sessionId);
      mode.restore(snapshot.mode(), snapshot.previousMode());
    } catch (Exception ignored) {
      mode.restore(com.agentcode.mode.AgentMode.ASK, com.agentcode.mode.AgentMode.ASK);
    }
  }

  void persistMode() {
    try {
      sessions.appendAgentMode(sessionId, mode.current(), mode.modeBeforePlan());
    } catch (Exception error) {
      warn("Warning: could not save session mode: " + error.getMessage());
    }
  }

  void restoreDelivery() {
    if (delivery == null) delivery = new com.agentcode.delivery.DeliveryController(workspace);
    com.agentcode.delivery.DeliverySessionBinding.restore(delivery, sessions, sessionId);
    com.agentcode.delivery.DeliverySessionBinding.persist(delivery, sessions, sessionId);
  }

  Path bindWorkspaceIfNeeded() {
    Path boundWorkspace = resolveSessionWorkspace(sessionId);
    if (!boundWorkspace.equals(projectCwd)) {
      workspace = boundWorkspace;
      if (evidenceLedger != null) evidenceLedger.switchWorkspace(boundWorkspace);
      permissions = permissions.rebind(boundWorkspace,
          new com.agentcode.permissions.ConsolePermissionPrompt(),
          mode,
          commandApprovalPrompt,
          networkGrants);
      mode.bindPermissions(permissions);
      messages.set(0, new ChatMessage.SystemMessage(promptFor(boundWorkspace)));
      say("Using session worktree " + boundWorkspace);
    }
    return boundWorkspace;
  }

  boolean save() {
    try {
      sessions.save(sessionId, messages, savedCount);
      savedCount = messages.size();
      pendingUnsavedBeforeTurn = 0;
      return true;
    } catch (Exception error) {
      warn("Warning: could not save session " + sessionId + ": " + error.getMessage());
      return false;
    }
  }

  boolean persistAutoCompact(CompactService.CompactResult result) {
    if (result.summary() == null || result.messages() == null) return false;
    try {
      sessions.appendCompactBoundary(sessionId, result.summary(), "auto", result.tokensBefore(), result.tokensAfter());
      int pendingUnsaved = Math.max(0, pendingUnsavedBeforeTurn);
      if (pendingUnsaved > 0) {
        int alreadySavedInCompacted = Math.max(1, result.messages().size() - pendingUnsaved);
        sessions.save(sessionId, result.messages(), alreadySavedInCompacted);
      }
      savedCount = result.messages().size();
      pendingUnsavedBeforeTurn = 0;
      return true;
    } catch (Exception error) {
      System.out.println("Warning: could not persist auto-compact for session "
          + sessionId + ": " + error.getMessage());
      return false;
    }
  }

  boolean appendManualCompact(CompactService.CompactResult result) {
    if (result.summary() == null) {
      savedCount = Math.min(savedCount, messages.size());
      return false;
    }
    try {
      sessions.appendCompactBoundary(sessionId, result.summary(), "manual", result.tokensBefore(), result.tokensAfter());
      savedCount = messages.size();
      return true;
    } catch (Exception error) {
      System.out.println("Warning: could not save compact boundary for session "
          + sessionId + ": " + error.getMessage());
      savedCount = Math.min(savedCount, messages.size());
      return false;
    }
  }

  boolean rename(String title) {
    try {
      sessions.rename(sessionId, title);
      return true;
    } catch (Exception error) {
      System.out.println("Warning: could not rename session " + sessionId + ": " + error.getMessage());
      return false;
    }
  }

  Path resolveSessionWorkspace(String targetSessionId) {
    if (targetSessionId == null || targetSessionId.isBlank()) return projectCwd;
    try {
      SessionStore.SessionSummary summary = sessions.list().stream()
          .filter(item -> item.id().equals(targetSessionId)).findFirst().orElse(null);
      return SessionWorkspace.resolve(projectCwd, summary);
    } catch (RuntimeException error) {
      throw error;
    } catch (Exception error) {
      throw new IllegalStateException("Unable to resolve session worktree: " + error.getMessage(), error);
    }
  }

  static String systemPrompt(Path cwd, PermissionManager permissions) {
    return InstructionLoader.systemPrompt(cwd, permissions.summary());
  }

  private void say(String message) {
    if (!quiet) System.out.println(message);
  }

  private void warn(String message) {
    if (quiet) System.err.println(message);
    else System.out.println(message);
  }

  String promptFor(Path cwd) {
    if (promptAssembler == null) return systemPrompt(cwd, permissions);
    PathRuleService.defaultFor(cwd).reload(cwd);
    StrategySnapshot snapshot = strategy == null ? StrategySnapshot.NONE : strategy.nextTurnSnapshot();
    var hint = new com.agentcode.context.RepoMapRankHint(
        "", editTracker == null ? java.util.List.of() : editTracker.paths());
    return promptAssembler.assemble(cwd, permissions.summary(), snapshot, hint);
  }

  /**
   * 按当前配置重建适配器和循环。本轮进行中不得调用，新配置从下一轮生效。
   */
  void rebuildRuntime() {
    if (config == null || tools == null) return;
    model = ModelAdapterFactory.create(config, tools, mockFlag);
    roleModels = new com.agentcode.model.RoleModelRegistry(config, tools, mockFlag, model);
    com.agentcode.tools.ExploreTool.bindModel(tools, roleModels.exploreAdapter());
    if (delivery == null) restoreDelivery();
    if (maxSteps <= 0) return;
    TestRunStore tests = testRunStore == null ? new TestRunStore() : testRunStore;
    testRunStore = tests;
    loop = new AgentLoop(model, tools,
        new ToolContext(workspace, permissions)
            .withFileReviewPrompt(fileReviewPrompt)
            .withModeController(mode)
            .withPathRuleService(PathRuleService.defaultFor(workspace))
            .withSecretReadPrompt(secretReadPrompt)
            .withTestRunStore(tests)
            .withSupportsImages(model.supportsImages())
            .withDeliveryController(delivery),
        maxSteps,
        new ConsoleAgentListener(this, model, workspace),
        config.contextWindow());
    loop.setTestRunStore(tests);
    loop.setHookService(new com.agentcode.hooks.HookService());
    loop.setMediaAttachmentResolver(new com.agentcode.tools.MediaAttachmentResolver());
    com.agentcode.tools.ExploreTool.bindMaxSteps(tools, maxSteps);
    if (checkpointService != null) loop.setCheckpointService(checkpointService);
    loop.setPlanConfirmPrompt(planConfirmPrompt);
    loop.setDeliveryController(delivery);
    loop.setDeliveryConfirmPrompt(deliveryConfirmPrompt);
    loop.setRoleModelRegistry(roleModels);
    loop.setProjectMapService(projectMapService);
    loop.setPromptAssembler(promptAssembler);
    loop.setRepoMapService(repoMapService);
    loop.setSymbolIndexService(symbolIndexService);
    loop.setSessionMcpCatalog(mcpCatalog);
    loop.setSessionStrategyState(strategy);
    loop.setExperienceRecorder(experience);
    loop.setVerifyAfterEdit(true);
    loop.setSessionEditTracker(editTracker);
    loop.setEvidenceLedger(evidenceLedger);
    loop.setEffortSettings(config.reasoningEffort(), effortFallback);
    loop.setResponseSurface(com.agentcode.instructions.ResponseSurface.TEXT);
    loop.setTurnMetricsRecorder(turnMetrics);
    if (turnReviewPrompt != null && checkpointService != null) {
      loop.setTurnReviewService(new com.agentcode.tools.TurnReviewService(checkpointService, turnReviewPrompt));
    }
    turns = new CliTurnExecutor(loop);
  }

  private String resolveResumeTarget(String requested) {
    if (!"__latest__".equals(requested)) return requested.trim();
    try {
      var summaries = sessions.list();
      return summaries.isEmpty() ? null : summaries.getFirst().id();
    } catch (Exception error) {
      return null;
    }
  }
}
