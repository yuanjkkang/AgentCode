package com.agentcode.core;

import com.agentcode.config.EffortFallbackState;
import com.agentcode.config.ReasoningEffort;
import com.agentcode.evaluation.TurnMetricsRecorder;
import com.agentcode.instructions.ResponseSurface;
import com.agentcode.model.ModelCallOptions;
import com.agentcode.tool.TurnCallScope;
import com.agentcode.evaluation.SessionStrategyState;
import com.agentcode.evaluation.StrategySnapshot;
import com.agentcode.reflection.ExperienceRecorder;
import com.agentcode.context.MicroCompactService;
import com.agentcode.context.CompactService;
import com.agentcode.context.ContextStats;
import com.agentcode.context.RepoMapRankHint;
import com.agentcode.context.ProjectMapService;
import com.agentcode.context.ProjectMapSnapshot;
import com.agentcode.context.RepoMapService;
import com.agentcode.context.SymbolIndexService;
import com.agentcode.context.TokenEstimator;
import com.agentcode.delivery.DeliveryConfirmChoice;
import com.agentcode.delivery.DeliveryConfirmDecision;
import com.agentcode.delivery.DeliveryConfirmNotes;
import com.agentcode.delivery.DeliveryConfirmPrompt;
import com.agentcode.delivery.DeliveryConfirmRequest;
import com.agentcode.delivery.DeliveryController;
import com.agentcode.delivery.DeliveryPath;
import com.agentcode.delivery.DeliverySessionState;
import com.agentcode.delivery.RejectingDeliveryConfirmPrompt;
import com.agentcode.model.ModelRole;
import com.agentcode.model.RoleModelRegistry;
import com.agentcode.context.ToolResultStorage;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.hooks.HookDecision;
import com.agentcode.hooks.HookService;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.PlanConfirmChoice;
import com.agentcode.mode.PlanConfirmDecision;
import com.agentcode.mode.PlanConfirmPrompt;
import com.agentcode.mode.PlanConfirmRequest;
import com.agentcode.mode.RejectingPlanConfirmPrompt;
import com.agentcode.mode.ToolAccessPolicy;
import com.agentcode.mode.TurnIntent;
import com.agentcode.mode.TurnIntentClassifier;
import com.agentcode.mcp.McpBackedTool;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.model.ModelAdapter;
import com.agentcode.session.CheckContext;
import com.agentcode.session.EvidenceChecker;
import com.agentcode.session.EvidenceKind;
import com.agentcode.tools.GrepFilesTool;
import com.agentcode.session.EvidenceLedger;
import com.agentcode.tool.SessionEditTracker;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tool.ToolResult;
import com.agentcode.tool.TurnVerificationState;
import com.agentcode.tool.VerificationOutcome;
import com.agentcode.tool.VerificationStatus;
import com.agentcode.tools.TestCommandDetector;
import com.agentcode.tools.TurnReviewService;
import com.agentcode.tools.VerifyCommandResolver;
import com.agentcode.tools.VerifyResolveResult;
import com.agentcode.tools.VerifyResolveStatus;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 执行一轮用户请求，直到最终助手回复、工具等待用户、协作式取消，或达到步数上限。
 *
 * <p>每一步都可能先做微压缩，再调用模型并执行工具批。完整摘要压缩只在一轮开始、
 * 且上下文已到临界时执行。各端通过 {@link AgentLoopListener} 观察进度。
 */
public class AgentLoop {
  private static final int DEFAULT_CONTEXT_WINDOW = 200_000;
  private static final int DEFAULT_COMPACT_TAIL_MESSAGES = 8;
  private static final int MAX_EMPTY_RESPONSE_RETRIES = 2;
  private static final String INTERRUPTED_MESSAGE = "(Interrupted)";
  private static final String SEARCH_REUSED_NOTICE = "本轮已经搜过。";

  private final ModelAdapter model;
  private final ToolRegistry tools;
  private ToolContext toolContext;
  private final int maxSteps;
  private final ToolResultStorage toolResultStorage;
  private final AgentLoopListener listener;
  private final int contextWindow;
  private volatile boolean cancelled;
  private int turnStartIndex;
  private GitCheckpointService checkpointService;
  private int turnCount;
  private PlanConfirmPrompt planConfirmPrompt = RejectingPlanConfirmPrompt.INSTANCE;
  private SystemPromptAssembler promptAssembler;
  private RepoMapService repoMapService;
  private SymbolIndexService symbolIndexService;
  private SessionMcpCatalog mcpCatalog;
  private TestRunStore testRunStore;
  private HookService hookService;
  private boolean runStopHook = true;
  private com.agentcode.tool.MediaAttachmentResolver mediaAttachmentResolver;
  private SessionStrategyState sessionStrategyState;
  private ExperienceRecorder experienceRecorder;
  private boolean verifyAfterEdit;
  private SessionEditTracker sessionEditTracker;
  private TurnVerificationState turnVerification;
  private String turnTaskText = "";
  private boolean trimNoticeSent;
  private int remainingSteps;
  private TurnReviewService turnReviewService;
  private String turnStartCheckpoint;
  private TurnIntent currentTurnIntent = TurnIntent.WORK;
  private long turnStartedAtMillis;
  private int turnToolCalls;
  private DeliveryController deliveryController;
  private DeliveryConfirmPrompt deliveryConfirmPrompt = RejectingDeliveryConfirmPrompt.INSTANCE;
  private RoleModelRegistry roleModels;
  private ProjectMapService projectMapService;
  private boolean projectMapNoticeSent;
  private String deliveryStopMessage;
  private EvidenceLedger evidenceLedger;
  private boolean evidenceCheckEnabled = true;
  private ReasoningEffort configuredEffort = ReasoningEffort.DEFAULT;
  private EffortFallbackState effortFallback = new EffortFallbackState();
  private ModelCallOptions callOptions;
  private TurnCallScope callScope;
  private TurnCallScope parentScope;
  private boolean nested;
  private ResponseSurface responseSurface;
  private TurnMetricsRecorder metrics;
  private long contextWaitMillis;
  private boolean turnCompacted;

  public AgentLoop(ModelAdapter model, ToolRegistry tools, ToolContext toolContext, int maxSteps) {
    this(model, tools, toolContext, maxSteps, AgentLoopListener.NOOP, DEFAULT_CONTEXT_WINDOW);
  }

  public AgentLoop(
      ModelAdapter model,
      ToolRegistry tools,
      ToolContext toolContext,
      int maxSteps,
      AgentLoopListener listener,
      int contextWindow
  ) {
    this.model = model;
    this.tools = tools;
    this.toolContext = toolContext;
    this.maxSteps = maxSteps;
    this.toolResultStorage = new ToolResultStorage();
    this.listener = listener == null ? AgentLoopListener.NOOP : listener;
    this.contextWindow = contextWindow <= 0 ? DEFAULT_CONTEXT_WINDOW : contextWindow;
  }

  /**
   * 从给定会话记录执行一轮，并返回更新后的消息。
   * 输入列表会被复制，调用方仍持有原来的集合。
   */
  public List<ChatMessage> runTurn(List<ChatMessage> initialMessages) throws Exception {
    TurnState state = prepareTurn(initialMessages);
    callOptions = null;
    callScope = nested ? parentScope : new TurnCallScope(configuredEffort, effortFallback);
    TurnMetricsRecorder recorder = metrics;
    if (recorder == null) return runPreparedTurn(state);
    recorder.begin(state.turnId, configuredEffort.protocolValue());
    List<ChatMessage> finished = null;
    try {
      finished = runPreparedTurn(state);
      return finished;
    } finally {
      recorder.finish(finished == null ? null : lastAssistantOfTurn(finished), callScope.nestedModelCalls());
    }
  }

  private String lastAssistantOfTurn(List<ChatMessage> messages) {
    // 压缩会让起始下标失效，因此同时以最后一条真实用户消息为界。
    int floor = Math.min(turnStartIndex, messages.size());
    for (int i = messages.size() - 1; i >= 0; i--) {
      ChatMessage message = messages.get(i);
      if (message instanceof ChatMessage.UserMessage user && turnTaskText.equals(user.content())) return null;
      if (message instanceof ChatMessage.AssistantMessage assistant) {
        return i >= floor || turnCompacted ? assistant.content() : null;
      }
    }
    return null;
  }

  /** 注入推理强度和会话级回退状态。未注入时不发送强度设置。 */
  public void setEffortSettings(ReasoningEffort effort, EffortFallbackState fallback) {
    this.configuredEffort = effort == null ? ReasoningEffort.DEFAULT : effort;
    this.effortFallback = fallback == null ? new EffortFallbackState() : fallback;
  }

  /** 把本循环标为探索子循环。 */
  public void setNestedCallScope(TurnCallScope scope) {
    this.nested = true;
    this.parentScope = scope;
    if (scope != null) setEffortSettings(scope.effort(), scope.fallback());
  }

  /** 注入呈现环境。未注入时不追加格式引导。 */
  public void setResponseSurface(ResponseSurface surface) {
    this.responseSurface = surface;
  }

  /** 注入耗时统计。未注入时不采集。 */
  public void setTurnMetricsRecorder(TurnMetricsRecorder recorder) {
    boolean first = this.metrics == null;
    this.metrics = recorder;
    if (recorder == null || !first || toolContext == null) return;
    var review = toolContext.fileReviewPrompt();
    var secret = toolContext.secretReadPrompt();
    toolContext = toolContext
        .withFileReviewPrompt(request -> timedContextPrompt(() -> review.review(request)))
        .withSecretReadPrompt(request -> timedContextPrompt(() -> secret.confirm(request)));
  }

  private <T> T timedContextPrompt(java.util.function.Supplier<T> ask) {
    long start = System.currentTimeMillis();
    try {
      return ask.get();
    } finally {
      contextWaitMillis += System.currentTimeMillis() - start;
    }
  }

  private long promptWaitMillis() {
    var permissions = toolContext == null ? null : toolContext.permissions();
    return contextWaitMillis + (permissions == null ? 0 : permissions.promptWaitMillis());
  }

  private void recordToolTime(long started, long waitedBefore) {
    if (metrics != null) metrics.recordTool(System.currentTimeMillis() - started, promptWaitMillis() - waitedBefore);
  }

  private void recordWait(long millis) {
    if (metrics != null) metrics.recordWait(millis);
  }

  private void drainNotices() {
    if (!nested && callScope != null) callScope.drainNotices(listener::onModelNotice);
  }

  private AgentStep nextStep(ModelAdapter adapter, List<ChatMessage> messages) throws Exception {
    if (callOptions == null) {
      // 在首次请求前计算，此时续做等选择已经完成。
      ModeController mode = toolContext == null ? null : toolContext.modeController();
      ReasoningEffort effort = nested ? EffortPolicy.forExplore(configuredEffort)
          : EffortPolicy.resolve(configuredEffort, turnTaskText, currentTurnIntent,
              mode == null ? null : mode.current(),
              deliveryController != null && deliveryController.snapshot().active());
      callOptions = new ModelCallOptions(effort, configuredEffort, effortFallback);
      if (metrics != null) metrics.setEffort(effort.protocolValue());
    }
    return adapter.next(requestMessages(messages), listener, visibleTools(), callOptions);
  }

  private List<ChatMessage> runPreparedTurn(TurnState state) throws Exception {
    if (deliveryStopMessage != null && !deliveryStopMessage.isBlank()) {
      state.messages.add(new ChatMessage.AssistantMessage(deliveryStopMessage));
      return finishTurn(state.messages);
    }
    if (deliveryController != null && deliveryController.snapshot().awaitingResumeChoice()) {
      String resume = openDeliveryConfirm("resume", "继续上次交付",
          DeliveryConfirmNotes.resumePrompt(deliveryController.snapshot().lastExitedTask()));
      if (resume != null) {
        state.messages.add(new ChatMessage.AssistantMessage(resume));
        if (deliveryController.snapshot().awaitingResumeChoice() || !deliveryController.snapshot().active()) {
          return finishTurn(state.messages);
        }
      }
    }
    if (deliveryController != null && deliveryController.snapshot().awaitingPathChoice()
        && !toolContext.headless()) {
      String path = openDeliveryConfirm("path", "选择路径", DeliveryConfirmNotes.pathPrompt());
      if (path != null) state.messages.add(new ChatMessage.AssistantMessage(path));
      // 询问路径的这一轮只完成选择，不改业务代码。
      return finishTurn(state.messages);
    }
    if (deliveryController != null && deliveryController.needsBaselineConfirm()
        && !toolContext.headless()) {
      String baseline = openDeliveryConfirm("baseline", "确认基线",
          DeliveryConfirmNotes.baselinePrompt());
      if (baseline != null) {
        state.messages.add(new ChatMessage.AssistantMessage(baseline));
        if (deliveryController.needsBaselineConfirm()) {
          return finishTurn(state.messages);
        }
      }
    }
    if (hookService != null) {
      hookService.load(toolContext.cwd());
      hookService.setAllowWorkspaceWrite(hookMayWriteWorkspace());
      if (hookService.loadFailed()) {
        state.messages.add(new ChatMessage.AssistantMessage(hookService.loadError()));
        return finishTurn(state.messages);
      }
    }
    int step = 0;
    remainingSteps = maxSteps;
    while (remainingSteps > 0) {
      if (stopIfCancelled(state)) return finishTurn(state.messages);
      refreshSystemPrompt(state);
      compactIfNeeded(state, step);
      if (stopIfCancelled(state)) return finishTurn(state.messages);

      AgentStep next = callModel(state);
      if (next == null) {
        state.messages.add(new ChatMessage.AssistantMessage("(Internal error: model returned null response)"));
        if (maybeVerify(state, true)) {
          remainingSteps--;
          continue;
        }
        return finishTurn(state.messages);
      }
      reportUsage(next);

      if (next instanceof AgentStep.AssistantStep assistant) {
        Optional<List<ChatMessage>> finished = handleAssistantStep(state, assistant);
        if (finished.isPresent()) return finished.get();
        if (stopIfCancelled(state)) return finishTurn(state.messages);
        step++;
        remainingSteps--;
        continue;
      }

      if (stopIfCancelled(state)) return finishTurn(state.messages);
      Optional<List<ChatMessage>> finished = executeToolBatch(state, (AgentStep.ToolCallsStep) next);
      if (finished.isPresent()) return finished.get();
      if (state.resetRemainingAfterPlanConfirm) {
        // 确认执行后把剩余步数重置为 maxSteps，避免探索阶段耗尽步数。
        remainingSteps = maxSteps;
        state.resetRemainingAfterPlanConfirm = false;
      } else {
        remainingSteps--;
      }
      step++;
    }

    state.messages.add(new ChatMessage.AssistantMessage("本轮达到步数上限，已停止。可缩小任务后再发。"));
    remainingSteps = 0;
    maybeVerify(state, false);
    return finishTurn(state.messages);
  }

  /**
   * 请求协作式取消当前轮。
   * 循环在模型调用和工具调用之间检查该标记，然后追加 {@code (Interrupted)}。
   * 不会强制打断正在进行的 I/O。
   * 可在 {@link #runTurn} 开始前调用，这样提交后立刻取消也不会丢失。
   */
  public void cancel() {
    cancelled = true;
  }

  /**
   * 开始新一轮前清除上一轮留下的取消标记。
   * {@link #runTurn} 不再自行清除，避免提交后、循环启动前到达的取消被抹掉。
   */
  public void resetCancellation() {
    cancelled = false;
  }

  /** 注入该会话的计划确认提示。未注入时视为停止，不能离开计划。 */
  public void setPlanConfirmPrompt(PlanConfirmPrompt planConfirmPrompt) {
    this.planConfirmPrompt = planConfirmPrompt == null
        ? RejectingPlanConfirmPrompt.INSTANCE
        : planConfirmPrompt;
  }

  /**
   * 挂接可选的回合前检查点服务。
   * 未注入服务，或检查点失败，都不会中止本轮。
   */
  public void setCheckpointService(GitCheckpointService checkpointService) {
    this.checkpointService = checkpointService;
  }

  /** 注入生产提示组装器。未注入时保持第二期行为，不改写已有系统提示。 */
  public void setPromptAssembler(SystemPromptAssembler promptAssembler) {
    this.promptAssembler = promptAssembler;
  }

  /** 注入与组装器共用的摘要服务。未注入时不主动失效缓存。 */
  public void setRepoMapService(RepoMapService repoMapService) {
    this.repoMapService = repoMapService;
  }

  /** 注入与查询工具共用的符号情报。未注入时尝试从已注册查询工具取出。 */
  public void setSymbolIndexService(SymbolIndexService symbolIndexService) {
    this.symbolIndexService = symbolIndexService;
  }

  /** 注入本会话阅读证据。未注入时不记录、不核对。 */
  public void setEvidenceLedger(EvidenceLedger evidenceLedger) {
    this.evidenceLedger = evidenceLedger;
    if (toolContext != null) toolContext = toolContext.withEvidenceLedger(evidenceLedger);
  }

  /** 子循环关闭结论核对。主循环保持核对。 */
  public void setEvidenceCheckEnabled(boolean evidenceCheckEnabled) {
    this.evidenceCheckEnabled = evidenceCheckEnabled;
  }

  /** 注入本轮测试结果存储。未注入时保持第三期行为，不记录测试。 */
  public void setTestRunStore(TestRunStore testRunStore) {
    this.testRunStore = testRunStore;
  }

  /** 计划、只读或评估轮不允许钩子改工作区文件。未注入模式且非评估轮时保持可写。 */
  private boolean hookMayWriteWorkspace() {
    if (currentTurnIntent == TurnIntent.ANSWER) return false;
    ModeController mode = toolContext.modeController();
    if (mode != null) {
      AgentMode current = mode.current();
      if (current == AgentMode.PLAN || current == AgentMode.READONLY) return false;
    }
    if (deliveryController != null) {
      DeliverySessionState snapshot = deliveryController.snapshot();
      if (snapshot.turnPath() == DeliveryPath.ASK_PATH || snapshot.awaitingPathChoice()) return false;
      if (snapshot.active() && (snapshot.stage() == com.agentcode.delivery.DeliveryStage.READ
          || snapshot.stage().documentStage())) {
        return false;
      }
    }
    return true;
  }

  /** 本轮钩子配置是否加载失败。无头据此决定退出码，避免误伤正文里提到 hooks.json 的回答。 */
  public boolean hookLoadFailed() {
    return hookService != null && hookService.loadFailed();
  }

  /** 子循环结束不跑 Stop。主循环保持默认开启。 */
  public void setRunStopHook(boolean runStopHook) {
    this.runStopHook = runStopHook;
  }

  /** 注入项目钩子。未注入时保持第三期行为。 */
  public void setHookService(HookService hookService) {
    this.hookService = hookService;
  }

  /** 注入图片附件解析器。未注入时请求不补图片二进制。 */
  public void setMediaAttachmentResolver(com.agentcode.tool.MediaAttachmentResolver mediaAttachmentResolver) {
    this.mediaAttachmentResolver = mediaAttachmentResolver;
  }

  /** 注入本会话 MCP 目录。未注入时可见工具只有内置工具。 */
  public void setSessionMcpCatalog(SessionMcpCatalog mcpCatalog) {
    this.mcpCatalog = mcpCatalog;
  }

  /** 注入当前会话策略。未注入时保持第五期行为，不改提示。 */
  public void setSessionStrategyState(SessionStrategyState sessionStrategyState) {
    this.sessionStrategyState = sessionStrategyState;
  }

  /** 注入经验链记录器。未注入时保持第五期行为，无头路径不注入。 */
  public void setExperienceRecorder(ExperienceRecorder experienceRecorder) {
    this.experienceRecorder = experienceRecorder;
  }

  /** 主循环打开改后验证。子循环和未注入时保持第六期结束行为。 */
  public void setVerifyAfterEdit(boolean verifyAfterEdit) {
    this.verifyAfterEdit = verifyAfterEdit;
  }

  /** 注入本会话改动列表。未注入时摘要排序不带会话改动文件。 */
  public void setSessionEditTracker(SessionEditTracker sessionEditTracker) {
    this.sessionEditTracker = sessionEditTracker;
  }

  /** 注入本轮审查服务。未注入时改前询问下不集中审查。 */
  public void setTurnReviewService(TurnReviewService turnReviewService) {
    this.turnReviewService = turnReviewService;
  }

  /** 注入交付控制器。未注入时保持日常路径，不追加交付拦截。 */
  public void setDeliveryController(DeliveryController deliveryController) {
    this.deliveryController = deliveryController;
    if (deliveryController != null) {
      this.toolContext = this.toolContext.withDeliveryController(deliveryController);
    }
  }

  /** 注入交付确认提示。未注入时视为先停在这里。 */
  public void setDeliveryConfirmPrompt(DeliveryConfirmPrompt deliveryConfirmPrompt) {
    this.deliveryConfirmPrompt = deliveryConfirmPrompt == null
        ? RejectingDeliveryConfirmPrompt.INSTANCE
        : deliveryConfirmPrompt;
  }

  /** 注入角色模型登记表。未注入时全部步骤继续使用会话适配器。 */
  public void setRoleModelRegistry(RoleModelRegistry roleModels) {
    this.roleModels = roleModels;
  }

  /** 注入项目地图服务。未注入时不追加项目地图。 */
  public void setProjectMapService(ProjectMapService projectMapService) {
    this.projectMapService = projectMapService;
  }

  /** 写文件或跑命令成功后立刻失效摘要和符号情报，后续请求重新扫描。 */
  private void invalidateRepoMapIfNeeded(String toolName, ToolResult result) {
    if (result == null || !result.ok() || !mayChangeWorkspace(toolName)) return;
    if (repoMapService != null) repoMapService.invalidate(toolContext.cwd());
    SymbolIndexService index = resolvedSymbolIndex();
    if (index != null) index.invalidate(toolContext.cwd());
    invalidateEvidenceAfterWrite(toolName);
  }

  private static boolean mayChangeWorkspace(String toolName) {
    return isWriteTool(toolName) || isRevertTool(toolName)
        || "run_command".equals(toolName) || "background_tasks".equals(toolName);
  }

  /** 查询前若需要重建情报，先通知三端同一句进度。 */
  private void noteSymbolIndexProgress(String toolName) {
    if (!isSymbolQuery(toolName)) return;
    SymbolIndexService index = resolvedSymbolIndex();
    if (index == null || toolContext == null || toolContext.cwd() == null) return;
    if (index.needsRebuild(toolContext.cwd())) {
      listener.onProgressMessage(SymbolIndexService.BUILDING_NOTICE);
    }
  }

  private void noteSymbolIndexFailure(String toolName, ToolResult result) {
    if (!isSymbolQuery(toolName) || result == null || result.output() == null) return;
    if (result.output().contains(SymbolIndexService.UNAVAILABLE_NOTICE)
        || result.output().startsWith("情报暂不可用")) {
      listener.onProgressMessage(SymbolIndexService.UNAVAILABLE_NOTICE);
    }
  }

  private SymbolIndexService resolvedSymbolIndex() {
    if (symbolIndexService != null) return symbolIndexService;
    if (tools == null) return null;
    var tool = tools.find("find_definition");
    if (tool instanceof com.agentcode.tools.SymbolQueryTool query) return query.index();
    return null;
  }

  private static boolean isSymbolQuery(String toolName) {
    return "find_definition".equals(toolName)
        || "find_references".equals(toolName)
        || "find_implementations".equals(toolName);
  }

  /** 每步先刷新系统提示，再进入压缩和模型调用。 */
  private void refreshSystemPrompt(TurnState state) {
    if (promptAssembler == null) return;
    String permissionSummary = toolContext.permissions() == null ? "" : toolContext.permissions().summary();
    StrategySnapshot snapshot = sessionStrategyState == null
        ? StrategySnapshot.NONE
        : sessionStrategyState.turnSnapshot();
    var assembled = promptAssembler.assembleTurn(
        toolContext.cwd(), permissionSummary, snapshot, currentRankHint());
    String prompt = assembled.text();
    if (assembled.taskTrimmed() && !trimNoticeSent) {
      trimNoticeSent = true;
      listener.onProgressMessage("仓库摘要已按当前任务裁剪");
    }
    prompt = appendProjectMap(prompt);
    prompt = appendDeliveryPrompt(prompt);
    if (experienceRecorder != null) experienceRecorder.recordInjected(assembled.bullets());
    if (state.messages.isEmpty() || !(state.messages.getFirst() instanceof ChatMessage.SystemMessage)) {
      state.messages.addFirst(new ChatMessage.SystemMessage(prompt));
      return;
    }
    state.messages.set(0, new ChatMessage.SystemMessage(prompt));
  }

  public boolean isCancelled() {
    return cancelled;
  }

  /** 复制会话记录，并在已配置时创建检查点。取消标记由调用方在新一轮开始前重置。 */
  private TurnState prepareTurn(List<ChatMessage> initialMessages) {
    List<ChatMessage> messages = new ArrayList<>(initialMessages);
    turnStartIndex = messages.size();
    turnCompacted = false;
    createCheckpointIfConfigured();
    if (testRunStore != null) testRunStore.beginTurn();
    if (sessionStrategyState != null) sessionStrategyState.beginTurn();
    if (experienceRecorder != null) experienceRecorder.beginTurn();
    turnVerification = verifyAfterEdit ? new TurnVerificationState() : null;
    turnTaskText = lastRealUserTask(messages);
    currentTurnIntent = TurnIntentClassifier.classify(turnTaskText);
    turnStartedAtMillis = System.currentTimeMillis();
    turnToolCalls = 0;
    trimNoticeSent = false;
    projectMapNoticeSent = false;
    remainingSteps = maxSteps;
    deliveryStopMessage = null;
    if (deliveryController != null) {
      toolContext = toolContext.withDeliveryController(deliveryController);
      deliveryStopMessage = deliveryController.beginTurn(turnTaskText, toolContext.headless());
      DeliverySessionState snapshot = deliveryController.snapshot();
      if (snapshot.turnPath() == DeliveryPath.ASK_PATH || snapshot.awaitingPathChoice()) {
        currentTurnIntent = TurnIntent.ANSWER;
      }
    }
    TurnState state = new TurnState(messages, UUID.randomUUID().toString().substring(0, 8));
    state.intent = currentTurnIntent;
    return state;
  }

  /** 尽力创建检查点。失败只记日志，本轮继续。 */
  private void createCheckpointIfConfigured() {
    turnStartCheckpoint = null;
    if (checkpointService == null) return;
    try {
      turnStartCheckpoint = checkpointService.createCheckpoint(toolContext.cwd(), turnCount++).orElse(null);
    } catch (Exception error) {
      System.err.println("[AgentCode] Checkpoint creation failed: " + error.getMessage());
    }
  }

  /**
   * 每一步都收缩工具结果。完整摘要压缩只在第一步执行，
   * 且仅当估算上下文达到 critical 或 blocked。
   */
  private void compactIfNeeded(TurnState state, int step) {
    state.messages = new ArrayList<>(MicroCompactService.microcompact(state.messages, contextWindow));
    ContextStats stats = TokenEstimator.compute(state.messages, contextWindow);
    listener.onContextStats(stats);
    if (step != 0 || !needsFullCompact(stats)) return;

    emitTurnActivity("compacting", "compact");
    CompactService.CompactResult compact = CompactService.compactWithStats(
        state.messages, DEFAULT_COMPACT_TAIL_MESSAGES, contextWindow, toolContext.cwd(), sessionModel());
    if (compact.summary() == null) return;
    state.messages = new ArrayList<>(compact.messages());
    turnCompacted = true;
    listener.onAutoCompact(compact);
    if (sessionStrategyState != null) sessionStrategyState.recordAutoCompact();
    listener.onContextStats(TokenEstimator.compute(state.messages, contextWindow));
  }

  private static boolean needsFullCompact(ContextStats stats) {
    return stats.level().needsFullCompact();
  }

  private Optional<List<ChatMessage>> handleAssistantStep(TurnState state, AgentStep.AssistantStep assistant) {
    String content = assistant.content() == null ? "" : assistant.content().trim();
    if (content.isEmpty() && state.emptyRetries < MAX_EMPTY_RESPONSE_RETRIES) {
      state.emptyRetries++;
      state.messages.add(new ChatMessage.UserMessage("Your last response was empty. Continue immediately."));
      return Optional.empty();
    }
    if (content.isEmpty()) {
      state.messages.add(new ChatMessage.AssistantMessage("Model returned an empty response.", assistant.usage(), false));
      return finishOrContinueAfterVerify(state, true);
    }
    if (assistant.kind() == AgentStep.Kind.PROGRESS) {
      listener.onProgressMessage(content);
      recordExperienceText(content);
      state.messages.add(new ChatMessage.AssistantProgressMessage(content, assistant.usage()));
      state.messages.add(new ChatMessage.UserMessage("Continue from your progress update with the next concrete step."));
      return Optional.empty();
    }
    ProviderUsage usage = assistant.usage();
    boolean missing = false;
    if (needsAnswerRetry(state, content)) {
      if (stopIfCancelled(state)) return Optional.of(finishTurn(state.messages));
      state.answerRetried = true;
      listener.onProgressMessage(AnswerGapChecker.RETRY_NOTICE);
      AgentStep retry = null;
      try {
        // 内部指令只进入本次请求副本，避免在会话里多出一条用户消息。
        List<ChatMessage> request = new ArrayList<>(state.messages);
        request.add(new ChatMessage.AssistantMessage(content));
        request.add(new ChatMessage.UserMessage(
            AnswerGapChecker.retryPrompt(turnTaskText, state.readPaths, state.searchedPaths)));
        retry = callModel(request);
      } catch (Exception error) {
        // 补答失败不让整轮失败，改为列出已读路径。
      }
      if (stopIfCancelled(state)) return Optional.of(finishTurn(state.messages));
      if (retry != null) reportUsage(retry);
      missing = true;
      // 补答返回的工具调用一律不执行。
      if (retry instanceof AgentStep.AssistantStep second && second.kind() != AgentStep.Kind.PROGRESS
          && second.content() != null && !second.content().isBlank()) {
        content = second.content().trim();
        usage = second.usage();
        missing = AnswerGapChecker.isMissingConclusion(content);
      }
    }
    String checked = checkFinalAnswer(content, state);
    // 说明段在核对之后追加，列出的已检索路径不会被误标成未知。
    if (missing) checked = checked + "\n\n" + AnswerGapChecker.gapNotice(state.readPaths, state.searchedPaths);
    listener.onAssistantMessage(checked);
    recordExperienceText(checked);
    state.messages.add(new ChatMessage.AssistantMessage(checked, usage, false));
    return finishOrContinueAfterVerify(state, true);
  }

  private boolean needsAnswerRetry(TurnState state, String content) {
    if (!evidenceCheckEnabled || resolvedLedger() == null) return false;
    if (state.answerRetried || state.changedWorkspace || state.planConfirmed) return false;
    if (state.readPaths.isEmpty() && state.searchedPaths.isEmpty()) return false;
    return AnswerGapChecker.shouldCheck(turnTaskText) && AnswerGapChecker.isMissingConclusion(content);
  }

  private Optional<List<ChatMessage>> executeToolBatch(TurnState state, AgentStep.ToolCallsStep toolCalls)
      throws Exception {
    if (toolCalls.calls() == null || toolCalls.calls().isEmpty()) {
      if (toolCalls.contentKind() != AgentStep.ContentKind.PROGRESS) {
        return finishOrContinueAfterVerify(state, true);
      }
      return Optional.empty();
    }

    appendToolCallPreface(state, toolCalls);
    ToolBatchResult batch = runToolCalls(state, toolCalls);
    if (batch.interrupted) {
      return Optional.of(finishTurn(state.messages));
    }

    List<ChatMessage.ToolResultMessage> budgetedResults = toolResultStorage.applyBatchBudget(batch.pendingResults);
    recordContextEvidence(state, batch, budgetedResults);
    Optional<List<ChatMessage>> finished;
    if (toolCalls.rawContent() != null) {
      state.messages.add(new ChatMessage.AssistantRawMessage(toolCalls.rawContent(), toolCalls.usage()));
      state.messages.addAll(budgetedResults);
      finished = batch.stoppedForUser ? finishOrContinueAfterVerify(state, false) : Optional.empty();
    } else {
      finished = appendStructuredToolResults(state, toolCalls, batch, budgetedResults);
    }
    if (finished.isPresent()) return finished;
    if (batch.deliveryDocText != null) return handleDeliveryConfirm(state, batch);
    if (batch.planText == null) return Optional.empty();
    return handlePlanConfirm(state, batch);
  }

  private void appendToolCallPreface(TurnState state, AgentStep.ToolCallsStep toolCalls) {
    if (toolCalls.content() == null || toolCalls.content().isBlank()) return;
    if (toolCalls.contentKind() == AgentStep.ContentKind.PROGRESS) {
      listener.onProgressMessage(toolCalls.content());
      recordExperienceText(toolCalls.content());
      if (toolCalls.rawContent() == null) {
        state.messages.add(new ChatMessage.AssistantProgressMessage(toolCalls.content(), toolCalls.usage()));
      }
      return;
    }
    listener.onAssistantMessage(toolCalls.content());
    recordExperienceText(toolCalls.content());
    if (toolCalls.rawContent() == null) {
      state.messages.add(new ChatMessage.AssistantMessage(toolCalls.content(), toolCalls.usage(), false));
    }
  }

  private void recordExperienceText(String text) {
    if (experienceRecorder != null) experienceRecorder.recordAssistantText(text);
  }

  private ToolBatchResult runToolCalls(TurnState state, AgentStep.ToolCallsStep toolCalls) throws Exception {
    if (allExplore(toolCalls.calls())) {
      return runExploreBatch(state, toolCalls);
    }
    ToolBatchResult batch = new ToolBatchResult();
    List<ToolCall> calls = toolCalls.calls();
    int index = 0;
    while (index < calls.size()) {
      if (cancelled) return interrupt(state, batch);
      int end = ReadOnlyBatchRunner.segmentEnd(index, calls.size(), i -> canRunInParallel(state, calls.get(i)));
      if (end - index >= 2) {
        if (!runParallelSegment(state, batch, calls.subList(index, end))) return interrupt(state, batch);
        if (batch.stoppedForUser) break;
        index = end;
        continue;
      }
      ToolCall call = calls.get(index++);
      ToolContext callContext = callContext(state, call);
      int testsBefore = beginCall(call, true);
      long started = System.currentTimeMillis();
      long waitedBefore = promptWaitMillis();
      ToolResult result;
      if (hookService != null) {
        HookDecision pre = hookService.preToolUse(call.toolName(), call.input(), callContext.cwd());
        if (!pre.allowed()) {
          result = ToolResult.error(pre.message());
        } else {
          result = executeTool(call.toolName(), call.input(), callContext, state);
          String postFailure = hookService.postToolUse(call.toolName(), call.input(), callContext.cwd());
          if (postFailure != null && !postFailure.isBlank()) {
            listener.onProgressMessage("PostToolUse 失败：" + postFailure);
          }
        }
      } else {
        result = executeTool(call.toolName(), call.input(), callContext, state);
      }
      recordToolTime(started, waitedBefore);
      drainNotices();
      if (settleCall(state, batch, call, result, testsBefore)) break;
    }
    return batch;
  }

  private ToolBatchResult interrupt(TurnState state, ToolBatchResult batch) {
    appendInterrupted(state.messages);
    batch.interrupted = true;
    return batch;
  }

  private ToolContext callContext(TurnState state, ToolCall call) {
    ToolContext callContext = toolContext.withTurnId(state.turnId).withToolCallId(call.id())
        .withTurnIntent(state.intent).withTurnCallScope(callScope);
    if (evidenceLedger != null) callContext = callContext.withEvidenceLedger(evidenceLedger);
    if (testRunStore != null) callContext = callContext.withTestRunStore(testRunStore);
    if (hookService != null) callContext = callContext.withHookService(hookService);
    if (currentAdapter().supportsImages()) callContext = callContext.withSupportsImages(true);
    return callContext.withMaxSteps(maxSteps);
  }

  /** 执行前的公共处理。并行段已统一报告过进度，结算时不再重复。 */
  private int beginCall(ToolCall call, boolean serial) {
    listener.onToolStart(call.toolName(), call.input());
    turnToolCalls++;
    if (serial) {
      emitTurnActivity("running_tool", call.toolName());
      noteSymbolIndexProgress(call.toolName());
    }
    if ("explore".equals(call.toolName())) {
      String goal = call.input() == null ? "" : call.input().path("goal").asText("");
      listener.onExploreStart(goal);
    }
    return testRunStore == null ? 0 : testRunStore.thisTurnCount();
  }

  /** 执行后的公共处理，只在循环线程上按原顺序调用。返回 true 表示本批到此为止。 */
  private boolean settleCall(TurnState state, ToolBatchResult batch, ToolCall call, ToolResult result,
      int testsBefore) {
    if ("explore".equals(call.toolName())) {
      listener.onExploreEnd(result == null ? "" : result.output());
      // 子循环是只读的，会把共享钩子改成禁写。主循环必须按本轮模式恢复。
      if (hookService != null) hookService.setAllowWorkspaceWrite(hookMayWriteWorkspace());
    }
    invalidateRepoMapIfNeeded(call.toolName(), result);
    if (result != null && result.ok() && mayChangeWorkspace(call.toolName())) {
      state.searchResults.clear();
      state.changedWorkspace = true;
    }
    noteSymbolIndexFailure(call.toolName(), result);
    recordEvidence(state, call, result);
    listener.onToolResult(call.toolName(), result.output(), !result.ok());
    if (sessionStrategyState != null && !skipFailedTestToolCount(call, result, testsBefore)) {
      sessionStrategyState.recordToolResult(result.ok());
    }
    notifyTestResultIfRecorded(testsBefore);
    noteTurnProgress(call.toolName(), call.input(), result, testsBefore);
    noteSearchOutcome(state, call.toolName(), result);
    emitTurnActivity("waiting_model", "");
    batch.executed.add(new ExecutedToolResult(call, result));
    batch.pendingResults.add(
        new ChatMessage.ToolResultMessage(
            call.id(),
            call.toolName(),
            result.output(),
            !result.ok(),
            metadataOnly(result.attachments())));
    if (result.awaitUser()) {
      batch.stoppedForUser = true;
      return true;
    }
    if ("present_plan".equals(call.toolName()) && result.ok()) {
      // 计划正文先写入结果；确认后再改成用户选择。同一批后续工具不再执行。
      batch.planText = result.output();
      batch.planCallId = call.id();
      return true;
    }
    if ("present_delivery_doc".equals(call.toolName()) && result.ok()) {
      batch.deliveryDocText = result.output();
      batch.deliveryDocCallId = call.id();
      return true;
    }
    return false;
  }

  /** 会被拒绝或带钩子的调用留给串行路径，保证行为不变。 */
  private boolean canRunInParallel(TurnState state, ToolCall call) {
    if (call == null || toolContext == null) return false;
    String name = call.toolName();
    ToolDefinition tool = tools.find(name);
    boolean mcpReadOnly = false;
    if (tool == null && mcpCatalog != null) {
      tool = mcpCatalog.find(toolContext.cwd(), name);
      mcpReadOnly = tool instanceof McpBackedTool backed && backed.readOnly();
    }
    if (tool == null) return false;
    if (hookService != null && (hookService.hasToolHooks(name)
        || ("explore".equals(name) && hookService.hasAnyToolHooks()))) {
      return false;
    }
    ModeController mode = toolContext.modeController();
    AgentMode current = mode == null ? null : mode.current();
    if (!ToolAccessPolicy.allows(current, state.intent, name, mcpReadOnly)) return false;
    ToolContext probe = toolContext.withTurnIntent(state.intent);
    if (com.agentcode.delivery.DeliveryWritePolicy.denyTool(probe, name, mcpReadOnly) != null) return false;
    return tool.canRunInParallel(call.input(), probe);
  }

  /** 返回 false 表示本段被取消。 */
  private boolean runParallelSegment(TurnState state, ToolBatchResult batch, List<ToolCall> calls) {
    emitTurnActivity("running_tool", calls.size() + " 个并行工具");
    calls.stream().filter(call -> isSymbolQuery(call.toolName())).findFirst()
        .ifPresent(call -> noteSymbolIndexProgress(call.toolName()));
    List<ToolContext> contexts = new ArrayList<>();
    List<ReadOnlyBatchRunner.Job> jobs = new ArrayList<>();
    java.util.Map<List<String>, Integer> firstSearch = new java.util.HashMap<>();
    boolean anyExplore = false;
    for (int i = 0; i < calls.size(); i++) {
      ToolCall call = calls.get(i);
      ToolContext ctx = callContext(state, call);
      contexts.add(ctx);
      boolean exploring = "explore".equals(call.toolName());
      anyExplore |= exploring;
      if ("grep_files".equals(call.toolName())) {
        List<String> key = GrepFilesTool.searchKey(toolContext.cwd(), call.input());
        boolean skip = state.searchResults.containsKey(key) || state.consecutiveEmptyGreps >= 3
            || firstSearch.containsKey(key);
        if (!skip) firstSearch.put(key, i);
        // 预算不碰 TurnState，缓存和空搜计数留到结算时处理。
        jobs.add(new ReadOnlyBatchRunner.Job(skip ? null : () -> tools.execute("grep_files", call.input(), ctx), false));
      } else {
        jobs.add(new ReadOnlyBatchRunner.Job(() -> executeTool(call.toolName(), call.input(), ctx, state), exploring));
      }
    }
    long started = System.currentTimeMillis();
    List<ToolResult> results;
    try {
      if (anyExplore && hookService != null) hookService.setAllowWorkspaceWrite(false);
      results = ReadOnlyBatchRunner.run(jobs, () -> cancelled, this::drainNotices);
    } finally {
      if (anyExplore && hookService != null) hookService.setAllowWorkspaceWrite(hookMayWriteWorkspace());
      recordToolTime(started, promptWaitMillis());
    }
    if (cancelled) return false;
    for (int i = 0; i < calls.size(); i++) {
      if (cancelled) return false;
      ToolCall call = calls.get(i);
      int testsBefore = beginCall(call, false);
      ToolResult result = results.get(i);
      if ("grep_files".equals(call.toolName())) {
        Integer first = firstSearch.get(GrepFilesTool.searchKey(toolContext.cwd(), call.input()));
        result = executeSearch(call.input(), contexts.get(i), state, first == null ? null : results.get(first));
      } else if ("explore".equals(call.toolName())) {
        result = withUnfinishedScope(call, result);
      }
      if (result == null) result = ToolResult.error("工具没有返回结果：" + call.toolName());
      if (settleCall(state, batch, call, result, testsBefore)) break;
    }
    return true;
  }

  private static ToolResult withUnfinishedScope(ToolCall call, ToolResult result) {
    if (result == null || result.ok()) return result;
    String output = result.output() == null ? "" : result.output();
    if (output.contains("未完成范围")) return result;
    String scope = call.input() == null ? "" : call.input().path("scope").asText("");
    return ToolResult.error(output + " 未完成范围：" + (scope.isBlank() ? "本次探索" : scope));
  }

  /** 上下文完整送达后才升级为阅读证据。 */
  private void recordContextEvidence(TurnState state, ToolBatchResult batch,
      List<ChatMessage.ToolResultMessage> budgeted) {
    for (int i = batch.executed.size() - 1; i >= 0; i--) {
      ExecutedToolResult entry = batch.executed.get(i);
      ToolResult result = entry.result();
      if (result == null || !result.ok()) continue;
      // 更早的检索内容可能已被这次改动覆盖。
      if (mayChangeWorkspace(entry.call().toolName())) return;
      List<String> paths = result.details().contextReadPaths();
      if (paths.isEmpty()) continue;
      if (!java.util.Objects.equals(batch.pendingResults.get(i).content(), budgeted.get(i).content())) continue;
      EvidenceLedger ledger = resolvedLedger();
      if (ledger != null) {
        for (String path : paths) recordTurnEvidence(state, ledger, path, EvidenceKind.READ);
      }
      listener.onContextRead(paths);
    }
  }

  /**
   * 只有成功提交的计划才打开确认界面。确认执行后本轮继续；修改或停止则结束本轮。
   */
  private Optional<List<ChatMessage>> handlePlanConfirm(TurnState state, ToolBatchResult batch) {
    replacePlanToolResult(state.messages, batch.planCallId, batch.planText);
    PlanConfirmDecision decision;
    long waitStart = System.currentTimeMillis();
    try {
      decision = planConfirmPrompt.confirm(new PlanConfirmRequest(batch.planText));
    } catch (RuntimeException error) {
      decision = new PlanConfirmDecision(PlanConfirmChoice.STOP);
    }
    recordWait(System.currentTimeMillis() - waitStart);
    if (decision == null) decision = new PlanConfirmDecision(PlanConfirmChoice.STOP);
    PlanConfirmChoice choice = decision.choice();
    if (toolContext.headless() && choice == PlanConfirmChoice.STOP) {
      // 无头不能确认计划。保留计划全文，避免结果里只剩“先停在这里”。
      replacePlanToolResult(state.messages, batch.planCallId,
          batch.planText + "\n当前是无头任务，计划已给出，本轮停在确认之前。");
    } else {
      replacePlanToolResult(state.messages, batch.planCallId, choiceLabel(choice));
    }

    if (cancelled) {
      appendInterrupted(state.messages);
      return Optional.of(finishTurn(state.messages));
    }
    if (choice == PlanConfirmChoice.EXECUTE_ASK || choice == PlanConfirmChoice.EXECUTE_EDIT_TURN) {
      ModeController mode = toolContext.modeController();
      if (mode != null) mode.confirmPlan(choice);
      // 内部继续指令只表示计划已确认，不能再走进度分支自动追加用户消息。
      state.messages.add(new ChatMessage.AssistantProgressMessage("计划已确认，本轮继续执行。"));
      state.intent = TurnIntent.WORK;
      currentTurnIntent = TurnIntent.WORK;
      state.resetRemainingAfterPlanConfirm = true;
      state.planConfirmed = true;
      return Optional.empty();
    }
    return finishOrContinueAfterVerify(state, false);
  }

  private static void replacePlanToolResult(List<ChatMessage> messages, String callId, String content) {
    for (int i = messages.size() - 1; i >= 0; i--) {
      ChatMessage message = messages.get(i);
      if (message instanceof ChatMessage.ToolResultMessage result
          && callId.equals(result.toolUseId())
          && "present_plan".equals(result.toolName())) {
        messages.set(i, new ChatMessage.ToolResultMessage(callId, "present_plan", content, false));
        return;
      }
    }
  }

  private static String choiceLabel(PlanConfirmChoice choice) {
    return switch (choice) {
      case EXECUTE_ASK -> "确认并开始执行";
      case EXECUTE_EDIT_TURN -> "确认并本轮允许编辑";
      case REVISE -> "继续修改计划";
      case STOP -> "先停在这里";
    };
  }

  private Optional<List<ChatMessage>> appendStructuredToolResults(
      TurnState state,
      AgentStep.ToolCallsStep toolCalls,
      ToolBatchResult batch,
      List<ChatMessage.ToolResultMessage> budgetedResults
  ) {
    for (int i = 0; i < batch.executed.size(); i++) {
      ExecutedToolResult entry = batch.executed.get(i);
      ChatMessage.ToolResultMessage toolResult = budgetedResults.get(i);
      state.messages.add(new ChatMessage.AssistantToolCallMessage(
          entry.call().id(),
          entry.call().toolName(),
          entry.call().input(),
          i == batch.executed.size() - 1 ? toolCalls.usage() : null));
      state.messages.add(toolResult);
      if (entry.result().awaitUser()) {
        state.messages.add(new ChatMessage.AssistantMessage(entry.result().output()));
        return finishOrContinueAfterVerify(state, false);
      }
    }
    return batch.stoppedForUser ? finishOrContinueAfterVerify(state, false) : Optional.empty();
  }

  private boolean stopIfCancelled(TurnState state) {
    if (!cancelled) return false;
    appendInterrupted(state.messages);
    return true;
  }

  private void appendInterrupted(List<ChatMessage> messages) {
    if (!messages.isEmpty()
        && messages.getLast() instanceof ChatMessage.AssistantMessage last
        && INTERRUPTED_MESSAGE.equals(last.content())) {
      return;
    }
    messages.add(new ChatMessage.AssistantMessage(INTERRUPTED_MESSAGE));
  }

  private void reportUsage(AgentStep next) {
    if (metrics != null) {
      ProviderUsage usage = next instanceof AgentStep.AssistantStep a ? a.usage()
          : next instanceof AgentStep.ToolCallsStep t ? t.usage() : null;
      if (usage != null) {
        metrics.recordUsage(usage.inputTokens(), usage.outputTokens(), usage.totalTokens(),
            usage.cacheReadInputTokens(), usage.source());
      }
    }
    if (next instanceof AgentStep.AssistantStep assistant) listener.onProviderUsage(assistant.usage());
    else if (next instanceof AgentStep.ToolCallsStep toolCalls) listener.onProviderUsage(toolCalls.usage());
  }

  /** 验证失败且允许继续时返回 empty，让循环再给模型一次机会。 */
  private Optional<List<ChatMessage>> finishOrContinueAfterVerify(TurnState state, boolean allowContinue) {
    if (maybeVerify(state, allowContinue)) return Optional.empty();
    maybeRecordAcceptance();
    maybeEnterAccept(state);
    maybeOpenAcceptConfirm(state);
    maybeOpenBaselineConfirm(state);
    maybeReviewTurn();
    return Optional.of(finishTurn(state.messages));
  }

  /**
   * 改前询问下本轮结束后集中审查工作区改动。用户可以接受或撤销。
   * 本轮允许编辑跳过审查；全部询问已在每次写入前确认；计划、只读和无头不审查。
   */
  private void maybeReviewTurn() {
    if (turnReviewService == null) return;
    ModeController mode = toolContext.modeController();
    if (mode == null || mode.current() != AgentMode.ASK) return;
    if (toolContext.headless()) return;
    long before = turnReviewService.waitMillis();
    turnReviewService.openTurnReview(toolContext.cwd(), turnStartCheckpoint);
    recordWait(turnReviewService.waitMillis() - before);
  }

  /**
   * 结束前按需验证。返回 true 表示本轮继续，不调用 finishTurn。
   * {@code allowContinue} 为 false 时，失败只展示，不把摘要回给模型。
   */
  private boolean maybeVerify(TurnState state, boolean allowContinue) {
    if (turnVerification == null) return false;
    if (state.intent == TurnIntent.ANSWER) return false;
    ModeController mode = toolContext.modeController();
    if (mode != null && (mode.current() == AgentMode.PLAN || mode.current() == AgentMode.READONLY)) {
      return false;
    }
    if (!turnVerification.needsVerify()) {
      VerificationOutcome last = turnVerification.lastOutcome();
      if (last != null) listener.onVerifyResult(last);
      if (last != null && last.status() == VerificationStatus.FAILED
          && !turnVerification.continuedAfterCurrentFail()
          && !turnVerification.voidedFail()) {
        return continueAfterVerifyFail(state, last, allowContinue);
      }
      return false;
    }
    VerifyResolveResult resolved = VerifyCommandResolver.resolve(toolContext.cwd());
    if (resolved.status() != VerifyResolveStatus.UNIQUE) {
      VerificationOutcome skipped = resolved.status() == VerifyResolveStatus.AMBIGUOUS
          ? VerificationOutcome.skipped("", "命令不唯一", "手动跑其中一条测试，或拆开工作区后再试")
          : VerificationOutcome.skipped("", "无法推断验证命令", "手动跑该项目的测试，或把项目改成可识别的结构");
      turnVerification.markSkipped(skipped);
      listener.onVerifyResult(skipped);
      return false;
    }
    String command = resolved.command().command();
    listener.onVerifyStart(command);
    var input = JsonNodeFactory.instance.objectNode().put("command", command).put("timeout", 300);
    String callId = "verify-" + UUID.randomUUID().toString().substring(0, 8);
    ToolContext callContext = toolContext.withTurnId(state.turnId).withToolCallId(callId)
        .withTurnIntent(state.intent);
    if (testRunStore != null) callContext = callContext.withTestRunStore(testRunStore);
    if (hookService != null) callContext = callContext.withHookService(hookService);
    listener.onToolStart("run_command", input);
    int testsBefore = testRunStore == null ? 0 : testRunStore.thisTurnCount();
    long verifyStart = System.currentTimeMillis();
    long verifyWaited = promptWaitMillis();
    ToolResult result;
    if (hookService != null) {
      HookDecision pre = hookService.preToolUse("run_command", input, callContext.cwd());
      if (!pre.allowed()) {
        result = ToolResult.error(pre.message());
      } else {
        result = executeTool("run_command", input, callContext, state);
        String postFailure = hookService.postToolUse("run_command", input, callContext.cwd());
        if (postFailure != null && !postFailure.isBlank()) {
          listener.onProgressMessage("PostToolUse 失败：" + postFailure);
        }
      }
    } else {
      result = executeTool("run_command", input, callContext, state);
    }
    recordToolTime(verifyStart, verifyWaited);
    listener.onToolResult("run_command", result == null ? "" : result.output(), result == null || !result.ok());
    if (sessionStrategyState != null && result != null
        && !skipFailedTestToolCount("run_command", input, result, testsBefore)) {
      sessionStrategyState.recordToolResult(result.ok());
    }
    notifyTestResultIfRecorded(testsBefore);
    if (cancelled) return false;
    VerificationOutcome outcome = outcomeFromVerify(command, result, testsBefore);
    if (outcome.status() == VerificationStatus.SKIPPED) turnVerification.markSkipped(outcome);
    else turnVerification.markTestOutcome(outcome);
    listener.onVerifyResult(outcome);
    if (outcome.status() == VerificationStatus.FAILED) {
      return continueAfterVerifyFail(state, outcome, allowContinue);
    }
    return false;
  }

  private boolean continueAfterVerifyFail(TurnState state, VerificationOutcome outcome, boolean allowContinue) {
    if (!allowContinue || remainingSteps <= 1) {
      appendVerifySummaryIfMissing(state, outcome);
      return false;
    }
    turnVerification.markContinuedAfterFail();
    state.messages.add(new ChatMessage.UserMessage(verifyFailMessage(outcome)));
    return true;
  }

  private void appendVerifySummaryIfMissing(TurnState state, VerificationOutcome outcome) {
    boolean present = state.messages.stream().anyMatch(message ->
        message instanceof ChatMessage.UserMessage user
            && user.content() != null
            && user.content().contains("验证失败"));
    if (!present) state.messages.add(new ChatMessage.UserMessage(verifyFailMessage(outcome)));
  }

  private static String verifyFailMessage(VerificationOutcome outcome) {
    return "验证失败。先看失败摘要，再改相关文件。\n" + outcome.summary();
  }

  private VerificationOutcome outcomeFromVerify(String command, ToolResult result, int testsBefore) {
    String output = result == null || result.output() == null ? "" : result.output();
    String lower = output.toLowerCase();
    if (result == null || !result.ok()) {
      if (lower.contains("timed out")) {
        return VerificationOutcome.skipped(command, "验证超时", "手动再跑，或收窄测试范围");
      }
      if (lower.contains("requires approval") || lower.contains("拒绝") || lower.contains("denied")
          || lower.contains("计划模式") || lower.contains("只读模式")) {
        return VerificationOutcome.skipped(command, "验证未执行：" + output, "批准后手动再跑，或恢复检查点");
      }
      if (lower.contains("not found") || lower.contains("no such file") || lower.contains("找不到")
          || lower.contains("无法启动") || output.contains("is not recognized")) {
        return VerificationOutcome.skipped(command, "验证命令不存在", "安装对应工具后重试，或手动换命令");
      }
      if (testRunStore != null && testRunStore.thisTurnCount() > testsBefore) {
        TestRunResult recorded = testRunStore.latest();
        String summary = recorded == null ? TestRunStore.summarize(false, output) : recorded.summary();
        return VerificationOutcome.failed(command, summary);
      }
      return VerificationOutcome.skipped(command, output.isBlank() ? "验证没跑成" : output, "查看原因后重试，或恢复检查点");
    }
    if (testRunStore != null && testRunStore.thisTurnCount() > testsBefore) {
      TestRunResult recorded = testRunStore.latest();
      if (recorded != null && recorded.passed()) return VerificationOutcome.passed(command);
      String summary = recorded == null ? TestRunStore.summarize(false, output) : recorded.summary();
      return VerificationOutcome.failed(command, summary);
    }
    return VerificationOutcome.passed(command);
  }

  private void noteTurnProgress(
      String toolName,
      com.fasterxml.jackson.databind.JsonNode input,
      ToolResult result,
      int testsBefore
  ) {
    if (result == null || !result.ok()) return;
    if (sessionEditTracker != null && isWriteTool(toolName)) {
      String path = input == null ? "" : input.path("path").asText("");
      if (!path.isBlank()) sessionEditTracker.record(path);
    }
    if (turnVerification == null) return;
    ModeController mode = toolContext.modeController();
    boolean blocked = mode != null && (mode.current() == AgentMode.PLAN || mode.current() == AgentMode.READONLY);
    if (isWriteTool(toolName) && !blocked) {
      turnVerification.markEdited();
      return;
    }
    if (isRevertTool(toolName)) {
      turnVerification.markReverted();
      return;
    }
    if (testRunStore != null && testRunStore.thisTurnCount() > testsBefore) {
      TestRunResult recorded = testRunStore.latest();
      if (recorded == null) return;
      if (recorded.passed()) turnVerification.markTestOutcome(VerificationOutcome.passed(recorded.command()));
      else turnVerification.markTestOutcome(VerificationOutcome.failed(recorded.command(), recorded.summary()));
    }
  }

  private boolean skipFailedTestToolCount(ToolCall call, ToolResult result, int testsBefore) {
    return skipFailedTestToolCount(call.toolName(), call.input(), result, testsBefore);
  }

  private boolean skipFailedTestToolCount(
      String toolName,
      com.fasterxml.jackson.databind.JsonNode input,
      ToolResult result,
      int testsBefore
  ) {
    if (!"run_command".equals(toolName) || result == null || result.ok()) return false;
    String command = input == null ? "" : input.path("command").asText("");
    if (!TestCommandDetector.detect(command, List.of())) return false;
    String output = result.output() == null ? "" : result.output().toLowerCase();
    if (output.contains("timed out")) return false;
    return testRunStore != null && testRunStore.thisTurnCount() > testsBefore;
  }

  private static boolean isWriteTool(String toolName) {
    return "write_file".equals(toolName) || "edit_file".equals(toolName)
        || "patch_file".equals(toolName) || "modify_file".equals(toolName);
  }

  private static boolean isRevertTool(String toolName) {
    return "undo".equals(toolName) || "undo_all".equals(toolName) || "checkpoint_restore".equals(toolName);
  }

  private RepoMapRankHint currentRankHint() {
    List<String> edits = sessionEditTracker == null ? List.of() : sessionEditTracker.paths();
    return new RepoMapRankHint(turnTaskText, edits);
  }

  private static String lastRealUserTask(List<ChatMessage> messages) {
    if (messages == null) return "";
    for (int i = messages.size() - 1; i >= 0; i--) {
      if (messages.get(i) instanceof ChatMessage.UserMessage user && user.content() != null) {
        String text = user.content();
        if (text.startsWith("Your last response was empty.")) continue;
        if (text.startsWith("Continue from your progress update")) continue;
        if (text.startsWith("验证失败。")) continue;
        return text;
      }
    }
    return "";
  }

  private List<ChatMessage> finishTurn(List<ChatMessage> messages) {
    if (cancelled) appendInterrupted(messages);
    if (!cancelled && sessionStrategyState != null && turnVerification != null) {
      sessionStrategyState.recordTurnVerification(turnVerification);
    }
    if (runStopHook && hookService != null && !hookService.loadFailed()) {
      String stopFailure = hookService.stop(toolContext.cwd());
      if (stopFailure != null && !stopFailure.isBlank()) {
        listener.onProgressMessage("Stop 失败：" + stopFailure);
      }
    }
    listener.onTurnComplete(messages, turnStartIndex);
    return messages;
  }

  /** 每次模型调用都按当前模式和本轮目标重算可见工具，确认计划后不能沿用启动时的快照。 */
  private List<ToolDefinition> visibleTools() {
    List<ToolDefinition> visible = new ArrayList<>(tools.list());
    if (mcpCatalog != null) visible.addAll(mcpCatalog.toolsFor(toolContext.cwd()));
    ModeController mode = toolContext.modeController();
    AgentMode current = mode == null ? null : mode.current();
    if (current == null && currentTurnIntent != TurnIntent.ANSWER) return visible;
    return ToolAccessPolicy.visibleTools(current, currentTurnIntent, visible);
  }

  /** 工具跑完后若刚写入测试结果，通知界面单独展示，不和普通 tool_result 混在一起。 */
  private void notifyTestResultIfRecorded(int testsBefore) {
    if (testRunStore == null || testRunStore.thisTurnCount() <= testsBefore) return;
    TestRunResult latest = testRunStore.latest();
    if (latest != null) listener.onTestResult(latest);
  }

  /** 先查内置注册表，未命中再查本会话 MCP 工具，并再次做模式和评估拦截。 */
  private ToolResult executeTool(
      String toolName,
      com.fasterxml.jackson.databind.JsonNode input,
      ToolContext callContext,
      TurnState state
  ) {
    if ("grep_files".equals(toolName)) {
      ToolResult searched = executeSearch(input, callContext, state, null);
      if (searched != null || tools.find(toolName) != null) return searched;
    }
    if (tools.find(toolName) != null) {
      return tools.execute(toolName, input, callContext);
    }
    if (mcpCatalog != null) {
      ToolDefinition dynamic = mcpCatalog.find(toolContext.cwd(), toolName);
      if (dynamic != null) {
        ModeController mode = toolContext.modeController();
        AgentMode current = mode == null ? null : mode.current();
        boolean mcpReadOnly = dynamic instanceof McpBackedTool backed && backed.readOnly();
        TurnIntent intent = callContext == null || callContext.turnIntent() == null
            ? TurnIntent.WORK
            : callContext.turnIntent();
        if (!ToolAccessPolicy.allows(current, intent, toolName, mcpReadOnly)) {
          return ToolResult.error(ToolAccessPolicy.denialMessage(
              current, intent, toolName, "执行 " + toolName));
        }
        String deliveryDenial = com.agentcode.delivery.DeliveryWritePolicy.denyTool(
            callContext, toolName, mcpReadOnly);
        if (deliveryDenial != null) return ToolResult.error(deliveryDenial);
        try {
          return dynamic.run(input, callContext);
        } catch (Exception error) {
          return ToolResult.error(error.getMessage() == null ? error.toString() : error.getMessage());
        }
      }
    }
    return ToolResult.error("Unknown tool: " + toolName);
  }

  private ToolResult executeSearch(com.fasterxml.jackson.databind.JsonNode input, ToolContext callContext,
      TurnState state, ToolResult precomputed) {
    state.searchReused = false;
    List<String> key = GrepFilesTool.searchKey(toolContext.cwd(), input);
    // 先查本轮缓存：达到空搜上限后，完全相同的搜索仍返回上次结果。
    ToolResult cached = state.searchResults.get(key);
    if (cached != null) {
      state.searchReused = true;
      return cached.withOutput(SEARCH_REUSED_NOTICE + "\n" + cached.output());
    }
    if (state.consecutiveEmptyGreps >= 3) {
      return ToolResult.error("连续 3 次文本搜索没有匹配。请先根据已读内容作答，不要继续换词搜索。");
    }
    if (tools.find("grep_files") == null) return null;
    ToolResult result = precomputed != null ? precomputed : tools.execute("grep_files", input, callContext);
    if (result != null && result.ok() && result.output() != null) {
      state.searchResults.put(key, result);
    }
    return result;
  }

  /**
   * 把模式约束和格式引导并入仅用于本次请求的开头系统消息，不写回会话。
   * 放在末尾时，部分模型会把它当成新消息来回应。
   */
  private List<ChatMessage> requestMessages(List<ChatMessage> messages) {
    List<ChatMessage> copy = new ArrayList<>(messages);
    if (mediaAttachmentResolver != null) {
      ToolContext resolveContext = toolContext;
      if (currentAdapter().supportsImages()) resolveContext = resolveContext.withSupportsImages(true);
      copy = new ArrayList<>(mediaAttachmentResolver.resolve(copy, resolveContext));
    }
    ModeController mode = toolContext.modeController();
    String constraint = mode == null ? "" : modeConstraint(mode.current(), toolContext.headless());
    if (currentTurnIntent == TurnIntent.ANSWER) {
      String answer = "本轮只要评估，先给出结论；写文件、改文件和跑命令会被拒绝。用户若要修改，需要再发一条明确要求。";
      constraint = constraint.isBlank() ? answer : constraint + answer;
    }
    if (deliveryController != null) {
      String delivery = deliveryController.promptBlock();
      if (delivery != null && !delivery.isBlank()) {
        constraint = constraint.isBlank() ? delivery : constraint + delivery;
      }
    }
    String guidance = SystemPromptAssembler.formatGuidance(responseSurface);
    if (constraint.isBlank() && guidance.isEmpty()) return copy;
    StringBuilder extra = new StringBuilder();
    boolean merge = !copy.isEmpty() && copy.getFirst() instanceof ChatMessage.SystemMessage;
    if (!constraint.isBlank()) extra.append(merge ? "## Current constraints\n" : "").append(constraint);
    if (!guidance.isEmpty()) {
      if (!extra.isEmpty()) extra.append("\n\n");
      extra.append("## Response format\n").append(guidance);
    }
    if (merge) {
      String base = ((ChatMessage.SystemMessage) copy.getFirst()).content();
      copy.set(0, new ChatMessage.SystemMessage((base == null ? "" : base) + "\n\n" + extra));
    } else {
      copy.addFirst(new ChatMessage.SystemMessage(extra.toString()));
    }
    return copy;
  }

  private static List<com.agentcode.tool.MediaAttachment> metadataOnly(
      List<com.agentcode.tool.MediaAttachment> attachments
  ) {
    if (attachments == null || attachments.isEmpty()) return List.of();
    return attachments.stream().map(com.agentcode.tool.MediaAttachment::metadataOnly).toList();
  }

  private static String modeConstraint(AgentMode mode, boolean headless) {
    return switch (mode) {
      case PLAN -> "当前是计划模式。先探索仓库，再用 present_plan 提交计划。普通问答直接回复，不要调用 present_plan。不要改文件，不要跑命令。";
      case READONLY -> "当前是只读模式。可以读、搜、提问，不要提出改文件或跑命令。";
      case ASK -> "当前是改前询问。可以改文件和跑命令。工作区内改文件直接写入，本轮结束后集中审查 Diff。已隔离且沙箱能关住的非删除、非已知联网命令直接跑；删除、联网和外部路径仍询问。";
      case EDIT_TURN -> headless
          ? "当前是本轮允许编辑。可以改文件和跑命令。无头编辑已跳过 Diff 确认，落盘前仍复核磁盘内容。"
          : "当前是本轮允许编辑。可以改文件和跑命令。工作区内改文件直接写入，本轮结束不强制审查 Diff。已隔离且沙箱能关住的非删除、非已知联网命令直接跑；删除、联网和外部路径仍询问。";
      case ASK_ALL -> "当前是全部询问。改文件和跑命令都要先询问，并确认每一次 Diff。";
    };
  }

  private static final class TurnState {
    private List<ChatMessage> messages;
    private final String turnId;
    private int emptyRetries;
    private boolean resetRemainingAfterPlanConfirm;
    private TurnIntent intent = TurnIntent.WORK;
    private int consecutiveEmptyGreps;
    private final java.util.Map<List<String>, ToolResult> searchResults = new java.util.HashMap<>();
    private boolean searchReused;
    private boolean usedReadingTools;
    private boolean wroteFiles;
    private boolean changedWorkspace;
    private boolean planConfirmed;
    private boolean answerRetried;
    private final java.util.Set<String> readPaths = new java.util.LinkedHashSet<>();
    private final java.util.Set<String> searchedPaths = new java.util.LinkedHashSet<>();

    private TurnState(List<ChatMessage> messages, String turnId) {
      this.messages = messages;
      this.turnId = turnId;
    }
  }

  private String checkFinalAnswer(String content, TurnState state) {
    EvidenceLedger ledger = resolvedLedger();
    if (!evidenceCheckEnabled || ledger == null) return content;
    boolean deliveryActive = deliveryController != null && deliveryController.snapshot().active();
    boolean dailyWriteOnly = state.wroteFiles && !state.usedReadingTools
        && state.intent != TurnIntent.ANSWER && !deliveryActive
        && (content == null || !(content.contains("结论") || content.contains("依据")
            || content.contains("未知") || content.contains("下一步")));
    CheckContext context = new CheckContext(
        state.intent == TurnIntent.ANSWER, deliveryActive, state.usedReadingTools, dailyWriteOnly);
    String checked = EvidenceChecker.apply(content, ledger, toolContext.cwd(), context);
    ledger.save();
    return checked;
  }

  private EvidenceLedger resolvedLedger() {
    if (evidenceLedger != null) return evidenceLedger;
    return toolContext == null ? null : toolContext.evidenceLedger();
  }

  private void recordEvidence(TurnState state, ToolCall call, ToolResult result) {
    EvidenceLedger ledger = resolvedLedger();
    if (ledger == null || result == null || !result.ok() || call == null) return;
    String toolName = call.toolName();
    if ("read_file".equals(toolName)) {
      recordTurnEvidence(state, ledger, com.agentcode.tools.ReadFileTool.requestedPath(call.input()),
          EvidenceKind.READ);
      state.usedReadingTools = true;
      return;
    }
    if ("grep_files".equals(toolName)) {
      state.usedReadingTools = true;
      for (String path : GrepFilesTool.hitPaths(result.output())) {
        recordTurnEvidence(state, ledger, path, EvidenceKind.SEARCH);
      }
      return;
    }
    if (isSymbolQuery(toolName)) {
      state.usedReadingTools = true;
      recordQueryHits(state, ledger, toolName, result.output());
      return;
    }
    if ("explore".equals(toolName)) {
      state.usedReadingTools = true;
      recordExploreEvidence(state, ledger, result.output());
      return;
    }
    if ("write_file".equals(toolName) || "edit_file".equals(toolName)
        || "patch_file".equals(toolName) || "modify_file".equals(toolName)) {
      String path = call.input() == null ? "" : call.input().path("path").asText("");
      if (path.isBlank() && call.input() != null) path = call.input().path("file_path").asText("");
      ledger.record(toolContext.cwd(), path, EvidenceKind.WRITE);
      state.wroteFiles = true;
    }
  }

  /** 记入会话账本，同时留下本轮实际拿到的路径，供补答使用。 */
  private void recordTurnEvidence(TurnState state, EvidenceLedger ledger, String raw, EvidenceKind kind) {
    String path = com.agentcode.fs.WorkspaceRelativePath.normalize(toolContext.cwd(), raw);
    if (path.isEmpty()) return;
    ledger.record(toolContext.cwd(), path, kind);
    if (!ledger.hasAnyValid(toolContext.cwd(), path)) return;
    if (kind == EvidenceKind.READ || kind == EvidenceKind.EXPLORE) state.readPaths.add(path);
    else state.searchedPaths.add(path);
  }

  private void recordQueryHits(TurnState state, EvidenceLedger ledger, String toolName, String output) {
    if (output == null || output.startsWith("没有找到") || output.startsWith("情报暂不可用")) return;
    for (String line : output.split("\n")) {
      if (com.agentcode.tools.SearchContextExpander.isContextLine(line)) continue;
      String path = pathFromQueryLine(toolName, line.trim());
      if (path != null) recordTurnEvidence(state, ledger, path, EvidenceKind.QUERY);
    }
  }

  private void recordExploreEvidence(TurnState state, EvidenceLedger ledger, String output) {
    if (output == null || output.startsWith("探索失败")) return;
    List<String> reads = sectionPaths(output, "已读路径：");
    List<String> cited = sectionPaths(output, "引用路径：");
    for (String path : reads) recordTurnEvidence(state, ledger, path, EvidenceKind.EXPLORE);
    for (String path : cited) {
      if (!reads.contains(path)) recordTurnEvidence(state, ledger, path, EvidenceKind.SEARCH);
    }
  }

  private static List<String> sectionPaths(String output, String header) {
    List<String> paths = new ArrayList<>();
    int start = output.indexOf(header);
    if (start < 0) return paths;
    String rest = output.substring(start + header.length());
    int next = rest.indexOf("\n已读路径：");
    if (next >= 0) rest = rest.substring(0, next);
    for (String line : rest.split("\n")) {
      String trimmed = line.trim();
      if (trimmed.startsWith("- ")) paths.add(trimmed.substring(2).replace('\\', '/'));
    }
    return paths;
  }

  private static String pathFromQueryLine(String toolName, String line) {
    if (line.isBlank() || line.startsWith("没有找到") || line.startsWith("同名")
        || line.startsWith("已截断") || line.startsWith("情报") || line.startsWith("当前语言")
        || line.startsWith("已有定位")) {
      return null;
    }
    int colon = line.indexOf(':');
    if (colon <= 0) return null;
    String head = line.substring(0, colon).trim();
    if ("find_references".equals(toolName)) return head.replace('\\', '/');
    int space = head.lastIndexOf(' ');
    String candidate = space >= 0 ? head.substring(space + 1) : head;
    return candidate.replace('\\', '/');
  }

  private void invalidateEvidenceAfterWrite(String toolName) {
    EvidenceLedger ledger = resolvedLedger();
    if (ledger == null) return;
    if ("undo".equals(toolName) || "undo_all".equals(toolName) || "checkpoint_restore".equals(toolName)
        || "run_command".equals(toolName) || "background_tasks".equals(toolName)) {
      ledger.switchWorkspace(toolContext.cwd());
    }
  }

  /** 调用模型前发出等待状态；超过 3 秒仍未返回时再通知一次。 */
  private AgentStep callModel(TurnState state) throws Exception {
    return callModel(state.messages);
  }

  private AgentStep callModel(List<ChatMessage> messages) throws Exception {
    emitTurnActivity("waiting_model", "");
    AtomicBoolean modelDone = new AtomicBoolean(false);
    Thread waitNotice = new Thread(() -> {
      try {
        Thread.sleep(3000);
      } catch (InterruptedException ignored) {
        return;
      }
      if (!modelDone.get() && !cancelled) emitTurnActivity("waiting_model", "");
    }, "agentcode-wait-model");
    waitNotice.setDaemon(true);
    waitNotice.start();
    long modelStart = System.currentTimeMillis();
    if (nested && parentScope != null) parentScope.countNestedModelCall();
    try {
      ModelAdapter primary = currentAdapter();
      try {
        return nextStep(primary, messages);
      } catch (Exception error) {
        if (primary == sessionModel()) throw error;
        listener.onProgressMessage("角色模型失败，改用当前会话模型重试一次。");
        try {
          return nextStep(sessionModel(), messages);
        } catch (Exception retry) {
          ModelRole role = currentRole();
          String name = roleModels == null ? "" : roleModels.displayName(role);
          throw new IllegalStateException("角色模型失败：" + role.label()
              + (name == null || name.isBlank() ? "" : "（" + name + "）")
              + "。请检查该角色配置，或改回只用当前会话模型。", retry);
        }
      }
    } finally {
      if (metrics != null) metrics.recordModelCall(System.currentTimeMillis() - modelStart);
      modelDone.set(true);
    }
  }

  private void emitTurnActivity(String phase, String detail) {
    if (cancelled) return;
    long elapsed = turnStartedAtMillis <= 0 ? 0 : Math.max(0, System.currentTimeMillis() - turnStartedAtMillis);
    listener.onTurnActivity(phase, detail == null ? "" : detail, turnToolCalls, elapsed);
  }

  /** 复用的搜索结果不改变空搜计数；纠正和复用说明通过进度通知各端。 */
  private void noteSearchOutcome(TurnState state, String toolName, ToolResult result) {
    if (!"grep_files".equals(toolName) || result == null || !result.ok()) return;
    if (state.searchReused) {
      state.searchReused = false;
      listener.onProgressMessage(SEARCH_REUSED_NOTICE);
      return;
    }
    String notice = GrepFilesTool.correctionNotice(result.output());
    if (!notice.isEmpty()) listener.onProgressMessage(notice);
    noteEmptyGrep(state, toolName, result);
  }

  /** 空 grep 不算工具失败，但进入本轮连续空搜计数。命中后清零。 */
  private static void noteEmptyGrep(TurnState state, String toolName, ToolResult result) {
    if (!"grep_files".equals(toolName) || result == null || !result.ok()) return;
    String output = result.output() == null ? "" : result.output();
    if (output.startsWith("没有匹配")) state.consecutiveEmptyGreps++;
    else state.consecutiveEmptyGreps = 0;
  }

  private static final class ToolBatchResult {
    private final List<ExecutedToolResult> executed = new ArrayList<>();
    private final List<ChatMessage.ToolResultMessage> pendingResults = new ArrayList<>();
    private boolean stoppedForUser;
    private boolean interrupted;
    private String planText;
    private String planCallId;
    private String deliveryDocText;
    private String deliveryDocCallId;
  }

  private String appendProjectMap(String prompt) {
    if (projectMapService == null) return prompt;
    boolean deliveryActive = deliveryController != null && deliveryController.snapshot().active();
    if (!projectMapService.shouldBuild(toolContext.cwd(), turnTaskText, deliveryActive)
        && (deliveryController == null || !deliveryController.needsProjectMap(turnTaskText))) {
      return prompt;
    }
    ProjectMapSnapshot snapshot = projectMapService.snapshot(toolContext.cwd(), turnTaskText);
    if (snapshot == null || snapshot.failed() || snapshot.text() == null || snapshot.text().isBlank()) {
      return prompt;
    }
    if (snapshot.trimmed() && !projectMapNoticeSent) {
      projectMapNoticeSent = true;
      listener.onProgressMessage(ProjectMapService.TRIM_MARK);
    }
    if (deliveryController != null) deliveryController.markMapReady();
    String block = "\n## Project map\n" + snapshot.text().trim() + "\n";
    String reminderEnd = "</system-reminder>";
    int endAt = prompt.lastIndexOf(reminderEnd);
    if (endAt >= 0) return prompt.substring(0, endAt) + block + prompt.substring(endAt);
    return prompt + "\n\n<system-reminder>" + block + reminderEnd;
  }

  private String appendDeliveryPrompt(String prompt) {
    if (deliveryController == null) return prompt;
    String block = deliveryController.promptBlock();
    if (roleModels != null && deliveryController.snapshot().active()) {
      ModelRole role = currentRole();
      block = (block == null ? "" : block + "\n") + "当前角色：" + role.label()
          + "。当前模型：" + roleModels.displayName(role) + "。";
    }
    if (block == null || block.isBlank()) return prompt;
    String reminderEnd = "</system-reminder>";
    int endAt = prompt.lastIndexOf(reminderEnd);
    String inserted = "\n## Delivery\n" + block.trim() + "\n";
    if (endAt >= 0) return prompt.substring(0, endAt) + inserted + prompt.substring(endAt);
    return prompt + "\n\n<system-reminder>" + inserted + reminderEnd;
  }

  private ModelAdapter sessionModel() {
    return roleModels == null ? model : roleModels.sessionAdapter();
  }

  private ModelRole currentRole() {
    if (deliveryController != null && deliveryController.snapshot().active()) {
      return deliveryController.currentRole();
    }
    return ModelRole.EXPLORE;
  }

  private ModelAdapter currentAdapter() {
    if (roleModels == null) return model;
    // 日常路径继续用会话模型。角色编制只在交付路径按阶段选用。
    if (deliveryController == null || !deliveryController.snapshot().active()) {
      return roleModels.sessionAdapter();
    }
    return roleModels.adapterFor(currentRole());
  }

  private static boolean allExplore(List<ToolCall> calls) {
    if (calls == null || calls.isEmpty()) return false;
    for (ToolCall call : calls) {
      if (call == null || !"explore".equals(call.toolName())) return false;
    }
    return true;
  }

  /** 同一批全是探索时最多同时跑 3 个。失败写明未完成范围，本轮继续。 */
  private ToolBatchResult runExploreBatch(TurnState state, AgentStep.ToolCallsStep toolCalls) throws Exception {
    ToolBatchResult batch = new ToolBatchResult();
    List<ToolCall> calls = toolCalls.calls();
    ExecutorService pool = Executors.newFixedThreadPool(Math.min(3, calls.size()));
    long batchStart = System.currentTimeMillis();
    try {
      if (hookService != null) hookService.setAllowWorkspaceWrite(false);
      List<Future<ToolResult>> futures = new ArrayList<>();
      for (ToolCall call : calls) {
        if (cancelled) {
          appendInterrupted(state.messages);
          batch.interrupted = true;
          return batch;
        }
        listener.onToolStart(call.toolName(), call.input());
        turnToolCalls++;
        String goal = call.input() == null ? "" : call.input().path("goal").asText("");
        listener.onExploreStart(goal);
        ToolContext callContext = toolContext.withTurnId(state.turnId).withToolCallId(call.id())
            .withTurnIntent(state.intent).withMaxSteps(maxSteps).withTurnCallScope(callScope);
        if (testRunStore != null) callContext = callContext.withTestRunStore(testRunStore);
        if (hookService != null) callContext = callContext.withHookService(hookService);
        ToolContext frozen = callContext;
        futures.add(pool.submit(() -> executeTool(call.toolName(), call.input(), frozen, state)));
      }
      for (int i = 0; i < calls.size(); i++) {
        ToolCall call = calls.get(i);
        ToolResult result;
        try {
          result = ReadOnlyBatchRunner.await(futures.get(i), this::drainNotices);
        } catch (Exception error) {
          String scope = call.input() == null ? "" : call.input().path("scope").asText("");
          result = ToolResult.error("探索失败，未完成范围：" + (scope.isBlank() ? call.input() : scope)
              + "。" + (error.getMessage() == null ? error.toString() : error.getMessage()));
        }
        drainNotices();
        result = withUnfinishedScope(call, result);
        // 纯探索批次不经过 runToolCalls 的逐个执行分支，必须在这里记账。
        recordEvidence(state, call, result);
        listener.onExploreEnd(result == null ? "" : result.output());
        listener.onToolResult(call.toolName(), result == null ? "" : result.output(), result == null || !result.ok());
        batch.executed.add(new ExecutedToolResult(call, result));
        batch.pendingResults.add(new ChatMessage.ToolResultMessage(
            call.id(), call.toolName(), result == null ? "" : result.output(),
            result == null || !result.ok(), List.of()));
      }
    } finally {
      pool.shutdownNow();
      recordToolTime(batchStart, promptWaitMillis());
      if (hookService != null) hookService.setAllowWorkspaceWrite(hookMayWriteWorkspace());
    }
    return batch;
  }

  private Optional<List<ChatMessage>> handleDeliveryConfirm(TurnState state, ToolBatchResult batch) {
    String message = openDeliveryConfirm("document",
        deliveryController == null ? "确认文档" : deliveryController.snapshot().stage().label(),
        batch.deliveryDocText);
    replaceDeliveryToolResult(state.messages, batch.deliveryDocCallId, message == null ? batch.deliveryDocText : message);
    if (deliveryController != null
        && deliveryController.snapshot().docStatus() == com.agentcode.delivery.DeliveryDocStatus.PENDING_CONFIRM) {
      return finishOrContinueAfterVerify(state, false);
    }
    state.messages.add(new ChatMessage.AssistantProgressMessage(
        message == null ? "文档确认已处理，本轮继续。" : message));
    return Optional.empty();
  }

  private String openDeliveryConfirm(String kind, String title, String body) {
    DeliveryConfirmDecision decision;
    String documentPath = "";
    if (deliveryController != null && ("document".equals(kind) || "accept".equals(kind))) {
      documentPath = com.agentcode.fs.WorkspaceRelativePath.normalize(
          toolContext.cwd(), deliveryController.snapshot().currentDocPath());
    }
    long waitStart = System.currentTimeMillis();
    try {
      decision = deliveryConfirmPrompt.confirm(new DeliveryConfirmRequest(kind, title, body, documentPath));
    } catch (RuntimeException error) {
      decision = new DeliveryConfirmDecision(DeliveryConfirmChoice.STOP);
    }
    recordWait(System.currentTimeMillis() - waitStart);
    if (decision == null) decision = new DeliveryConfirmDecision(DeliveryConfirmChoice.STOP);
    if (toolContext.headless() && decision.choice() == DeliveryConfirmChoice.STOP) {
      return DeliveryConfirmNotes.headlessStop();
    }
    if (deliveryController == null) return "当前没有交付控制器。";
    if ("baseline".equals(kind)) {
      return deliveryController.confirmBaseline(decision.choice(), null);
    }
    return deliveryController.applyConfirm(decision.choice());
  }

  private void maybeRecordAcceptance() {
    if (deliveryController == null) return;
    DeliverySessionState snapshot = deliveryController.snapshot();
    if (snapshot.stage() != com.agentcode.delivery.DeliveryStage.ACCEPT) return;
    try {
      java.nio.file.Path file = java.nio.file.Path.of(snapshot.currentDocPath());
      if (!java.nio.file.Files.isRegularFile(file)) return;
      String text = java.nio.file.Files.readString(file);
      java.util.List<com.agentcode.delivery.AcceptanceItem> items = new java.util.ArrayList<>();
      for (com.agentcode.delivery.AcceptanceItem item : snapshot.acceptanceItems()) {
        String result = "";
        if (text.contains(item.index() + ".") && text.contains("失败") && lineHas(text, item, "失败")) result = "失败";
        else if (lineHas(text, item, "无法自动验证")) result = "无法自动验证";
        else if (lineHas(text, item, "通过")) result = "通过";
        items.add(new com.agentcode.delivery.AcceptanceItem(item.index(), item.text(), result));
      }
      if (!items.isEmpty()) deliveryController.recordAcceptance(items);
    } catch (Exception ignored) {
      // 读不到验收记录时保持原清单，不把交付标成完成。
    }
  }

  private static boolean lineHas(
      String text, com.agentcode.delivery.AcceptanceItem item, String mark) {
    for (String line : text.split("\n")) {
      if (line.contains(String.valueOf(item.index())) && line.contains(mark)) return true;
    }
    return false;
  }

  private void maybeEnterAccept(TurnState state) {
    if (deliveryController == null) return;
    String last = "";
    for (int i = state.messages.size() - 1; i >= 0; i--) {
      if (state.messages.get(i) instanceof ChatMessage.AssistantMessage assistant) {
        last = assistant.content() == null ? "" : assistant.content();
        break;
      }
    }
    boolean failed = turnVerification != null && turnVerification.lastOutcome() != null
        && turnVerification.lastOutcome().status() == VerificationStatus.FAILED;
    String notice = deliveryController.tryEnterAccept(last, failed);
    if (notice != null && !notice.isBlank()) listener.onProgressMessage(notice);
  }

  private void maybeOpenBaselineConfirm(TurnState state) {
    if (deliveryController == null || !deliveryController.needsBaselineConfirm()) return;
    String message = openDeliveryConfirm("baseline", "确认基线", DeliveryConfirmNotes.baselinePrompt());
    if (message != null && !message.isBlank()) {
      state.messages.add(new ChatMessage.AssistantMessage(message));
    }
  }

  private void maybeOpenAcceptConfirm(TurnState state) {
    if (deliveryController == null) return;
    DeliverySessionState snapshot = deliveryController.snapshot();
    if (snapshot.stage() != com.agentcode.delivery.DeliveryStage.ACCEPT) return;
    if (snapshot.hasFailedAcceptance() || snapshot.acceptanceItems().isEmpty()) return;
    String message = openDeliveryConfirm("accept", "验收收口", DeliveryConfirmNotes.acceptPrompt());
    if (message != null && !message.isBlank()) {
      state.messages.add(new ChatMessage.AssistantMessage(message));
    }
  }

  private static void replaceDeliveryToolResult(List<ChatMessage> messages, String callId, String content) {
    for (int i = messages.size() - 1; i >= 0; i--) {
      ChatMessage message = messages.get(i);
      if (message instanceof ChatMessage.ToolResultMessage result
          && callId.equals(result.toolUseId())
          && "present_delivery_doc".equals(result.toolName())) {
        messages.set(i, new ChatMessage.ToolResultMessage(callId, "present_delivery_doc", content, false));
        return;
      }
    }
  }

  private record ExecutedToolResult(ToolCall call, ToolResult result) {
  }
}
