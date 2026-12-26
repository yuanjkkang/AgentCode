package com.agentcode.core;

import com.agentcode.evaluation.SessionStrategyState;
import com.agentcode.evaluation.StrategySnapshot;
import com.agentcode.reflection.ExperienceRecorder;
import com.agentcode.context.MicroCompactService;
import com.agentcode.context.CompactService;
import com.agentcode.context.ContextStats;
import com.agentcode.context.RepoMapService;
import com.agentcode.context.TokenEstimator;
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
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.model.ModelAdapter;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tool.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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

  private final ModelAdapter model;
  private final ToolRegistry tools;
  private final ToolContext toolContext;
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
  private SessionMcpCatalog mcpCatalog;
  private TestRunStore testRunStore;
  private HookService hookService;
  private boolean runStopHook = true;
  private com.agentcode.tool.MediaAttachmentResolver mediaAttachmentResolver;
  private SessionStrategyState sessionStrategyState;
  private ExperienceRecorder experienceRecorder;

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
    if (hookService != null) {
      hookService.load(toolContext.cwd());
      hookService.setAllowWorkspaceWrite(hookMayWriteWorkspace());
      if (hookService.loadFailed()) {
        state.messages.add(new ChatMessage.AssistantMessage(hookService.loadError()));
        return finishTurn(state.messages);
      }
    }
    int step = 0;
    int remaining = maxSteps;
    while (remaining > 0) {
      if (stopIfCancelled(state)) return finishTurn(state.messages);
      refreshSystemPrompt(state);
      compactIfNeeded(state, step);
      if (stopIfCancelled(state)) return finishTurn(state.messages);

      AgentStep next = model.next(requestMessages(state.messages), listener, visibleTools());
      if (next == null) {
        state.messages.add(new ChatMessage.AssistantMessage("(Internal error: model returned null response)"));
        return finishTurn(state.messages);
      }
      reportUsage(next);

      if (next instanceof AgentStep.AssistantStep assistant) {
        Optional<List<ChatMessage>> finished = handleAssistantStep(state, assistant);
        if (finished.isPresent()) return finished.get();
        if (stopIfCancelled(state)) return finishTurn(state.messages);
        step++;
        remaining--;
        continue;
      }

      if (stopIfCancelled(state)) return finishTurn(state.messages);
      Optional<List<ChatMessage>> finished = executeToolBatch(state, (AgentStep.ToolCallsStep) next);
      if (finished.isPresent()) return finished.get();
      if (state.resetRemainingAfterPlanConfirm) {
        // 确认执行后把剩余步数重置为 maxSteps，避免探索阶段耗尽步数。
        remaining = maxSteps;
        state.resetRemainingAfterPlanConfirm = false;
      } else {
        remaining--;
      }
      step++;
    }

    state.messages.add(new ChatMessage.AssistantMessage("本轮达到步数上限，已停止。可缩小任务后再发。"));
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

  /** 注入本轮测试结果存储。未注入时保持第三期行为，不记录测试。 */
  public void setTestRunStore(TestRunStore testRunStore) {
    this.testRunStore = testRunStore;
  }

  /** 计划或只读模式不允许钩子改工作区文件。未注入模式时保持可写。 */
  private boolean hookMayWriteWorkspace() {
    ModeController mode = toolContext.modeController();
    if (mode == null) return true;
    AgentMode current = mode.current();
    return current != AgentMode.PLAN && current != AgentMode.READONLY;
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

  /** 写文件或跑命令成功后立刻失效摘要，后续请求重新扫描。 */
  private void invalidateRepoMapIfNeeded(String toolName, ToolResult result) {
    if (repoMapService == null || result == null || !result.ok()) return;
    if (toolName == null) return;
    switch (toolName) {
      case "write_file", "edit_file", "patch_file", "modify_file",
          "undo", "undo_all", "checkpoint_restore",
          "run_command", "background_tasks" -> repoMapService.invalidate(toolContext.cwd());
      default -> {
      }
    }
  }

  /** 每步先刷新系统提示，再进入压缩和模型调用。 */
  private void refreshSystemPrompt(TurnState state) {
    if (promptAssembler == null) return;
    String permissionSummary = toolContext.permissions() == null ? "" : toolContext.permissions().summary();
    StrategySnapshot snapshot = sessionStrategyState == null
        ? StrategySnapshot.NONE
        : sessionStrategyState.turnSnapshot();
    var assembled = promptAssembler.assembleTurn(toolContext.cwd(), permissionSummary, snapshot);
    String prompt = assembled.text();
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
    createCheckpointIfConfigured();
    if (testRunStore != null) testRunStore.beginTurn();
    if (sessionStrategyState != null) sessionStrategyState.beginTurn();
    if (experienceRecorder != null) experienceRecorder.beginTurn();
    return new TurnState(messages, UUID.randomUUID().toString().substring(0, 8));
  }

  /** 尽力创建检查点。失败只记日志，本轮继续。 */
  private void createCheckpointIfConfigured() {
    if (checkpointService == null) return;
    try {
      checkpointService.createCheckpoint(toolContext.cwd(), turnCount++);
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

    CompactService.CompactResult compact = CompactService.compactWithStats(
        state.messages, DEFAULT_COMPACT_TAIL_MESSAGES, contextWindow, toolContext.cwd(), model);
    if (compact.summary() == null) return;
    state.messages = new ArrayList<>(compact.messages());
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
      return Optional.of(finishTurn(state.messages));
    }
    if (assistant.kind() == AgentStep.Kind.PROGRESS) {
      listener.onProgressMessage(content);
      recordExperienceText(content);
      state.messages.add(new ChatMessage.AssistantProgressMessage(content, assistant.usage()));
      state.messages.add(new ChatMessage.UserMessage("Continue from your progress update with the next concrete step."));
      return Optional.empty();
    }
    listener.onAssistantMessage(content);
    recordExperienceText(content);
    state.messages.add(new ChatMessage.AssistantMessage(content, assistant.usage(), false));
    return Optional.of(finishTurn(state.messages));
  }

  private Optional<List<ChatMessage>> executeToolBatch(TurnState state, AgentStep.ToolCallsStep toolCalls)
      throws Exception {
    if (toolCalls.calls() == null || toolCalls.calls().isEmpty()) {
      if (toolCalls.contentKind() != AgentStep.ContentKind.PROGRESS) {
        return Optional.of(finishTurn(state.messages));
      }
      return Optional.empty();
    }

    appendToolCallPreface(state, toolCalls);
    ToolBatchResult batch = runToolCalls(state, toolCalls);
    if (batch.interrupted) {
      return Optional.of(finishTurn(state.messages));
    }

    List<ChatMessage.ToolResultMessage> budgetedResults = toolResultStorage.applyBatchBudget(batch.pendingResults);
    Optional<List<ChatMessage>> finished;
    if (toolCalls.rawContent() != null) {
      state.messages.add(new ChatMessage.AssistantRawMessage(toolCalls.rawContent(), toolCalls.usage()));
      state.messages.addAll(budgetedResults);
      finished = batch.stoppedForUser ? Optional.of(finishTurn(state.messages)) : Optional.empty();
    } else {
      finished = appendStructuredToolResults(state, toolCalls, batch, budgetedResults);
    }
    if (finished.isPresent()) return finished;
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
    ToolBatchResult batch = new ToolBatchResult();
    for (ToolCall call : toolCalls.calls()) {
      if (cancelled) {
        appendInterrupted(state.messages);
        batch.interrupted = true;
        return batch;
      }
      listener.onToolStart(call.toolName(), call.input());
      ToolContext callContext = toolContext.withTurnId(state.turnId).withToolCallId(call.id());
      if (testRunStore != null) callContext = callContext.withTestRunStore(testRunStore);
      if (hookService != null) callContext = callContext.withHookService(hookService);
      if (model.supportsImages()) callContext = callContext.withSupportsImages(true);
      callContext = callContext.withMaxSteps(maxSteps);
      int testsBefore = testRunStore == null ? 0 : testRunStore.thisTurnCount();
      boolean exploring = "explore".equals(call.toolName());
      if (exploring) {
        String goal = call.input() == null ? "" : call.input().path("goal").asText("");
        listener.onExploreStart(goal);
      }
      ToolResult result;
      if (hookService != null) {
        HookDecision pre = hookService.preToolUse(call.toolName(), call.input(), callContext.cwd());
        if (!pre.allowed()) {
          result = ToolResult.error(pre.message());
        } else {
          result = executeTool(call.toolName(), call.input(), callContext);
          String postFailure = hookService.postToolUse(call.toolName(), call.input(), callContext.cwd());
          if (postFailure != null && !postFailure.isBlank()) {
            listener.onProgressMessage("PostToolUse 失败：" + postFailure);
          }
        }
      } else {
        result = executeTool(call.toolName(), call.input(), callContext);
      }
      if (exploring) {
        listener.onExploreEnd(result == null ? "" : result.output());
        // 子循环是只读的，会把共享钩子改成禁写。主循环必须按本轮模式恢复。
        if (hookService != null) hookService.setAllowWorkspaceWrite(hookMayWriteWorkspace());
      }
      invalidateRepoMapIfNeeded(call.toolName(), result);
      listener.onToolResult(call.toolName(), result.output(), !result.ok());
      if (sessionStrategyState != null) sessionStrategyState.recordToolResult(result.ok());
      notifyTestResultIfRecorded(testsBefore);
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
        break;
      }
      if ("present_plan".equals(call.toolName()) && result.ok()) {
        // 计划正文先写入结果；确认后再改成用户选择。同一批后续工具不再执行。
        batch.planText = result.output();
        batch.planCallId = call.id();
        break;
      }
    }
    return batch;
  }

  /**
   * 只有成功提交的计划才打开确认界面。确认执行后本轮继续；修改或停止则结束本轮。
   */
  private Optional<List<ChatMessage>> handlePlanConfirm(TurnState state, ToolBatchResult batch) {
    replacePlanToolResult(state.messages, batch.planCallId, batch.planText);
    PlanConfirmDecision decision;
    try {
      decision = planConfirmPrompt.confirm(new PlanConfirmRequest(batch.planText));
    } catch (RuntimeException error) {
      decision = new PlanConfirmDecision(PlanConfirmChoice.STOP);
    }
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
      state.resetRemainingAfterPlanConfirm = true;
      return Optional.empty();
    }
    return Optional.of(finishTurn(state.messages));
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
        return Optional.of(finishTurn(state.messages));
      }
    }
    return batch.stoppedForUser ? Optional.of(finishTurn(state.messages)) : Optional.empty();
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
    if (next instanceof AgentStep.AssistantStep assistant) listener.onProviderUsage(assistant.usage());
    else if (next instanceof AgentStep.ToolCallsStep toolCalls) listener.onProviderUsage(toolCalls.usage());
  }

  private List<ChatMessage> finishTurn(List<ChatMessage> messages) {
    if (cancelled) appendInterrupted(messages);
    if (runStopHook && hookService != null && !hookService.loadFailed()) {
      String stopFailure = hookService.stop(toolContext.cwd());
      if (stopFailure != null && !stopFailure.isBlank()) {
        listener.onProgressMessage("Stop 失败：" + stopFailure);
      }
    }
    listener.onTurnComplete(messages, turnStartIndex);
    return messages;
  }

  /** 每次模型调用都按当前模式重算可见工具，确认计划后不能沿用启动时的快照。 */
  private List<ToolDefinition> visibleTools() {
    List<ToolDefinition> visible = new ArrayList<>(tools.list());
    if (mcpCatalog != null) visible.addAll(mcpCatalog.toolsFor(toolContext.cwd()));
    ModeController mode = toolContext.modeController();
    if (mode == null) return visible;
    return ToolAccessPolicy.visibleTools(mode.current(), visible);
  }

  /** 工具跑完后若刚写入测试结果，通知界面单独展示，不和普通 tool_result 混在一起。 */
  private void notifyTestResultIfRecorded(int testsBefore) {
    if (testRunStore == null || testRunStore.thisTurnCount() <= testsBefore) return;
    TestRunResult latest = testRunStore.latest();
    if (latest != null) listener.onTestResult(latest);
  }

  /** 先查内置注册表，未命中再查本会话 MCP 工具，并再次做模式拦截。 */
  private ToolResult executeTool(String toolName, com.fasterxml.jackson.databind.JsonNode input, ToolContext callContext) {
    if (tools.find(toolName) != null) {
      return tools.execute(toolName, input, callContext);
    }
    if (mcpCatalog != null) {
      ToolDefinition dynamic = mcpCatalog.find(toolContext.cwd(), toolName);
      if (dynamic != null) {
        ModeController mode = toolContext.modeController();
        AgentMode current = mode == null ? null : mode.current();
        if (current != null && !ToolAccessPolicy.allows(current, toolName)) {
          return ToolResult.error(ToolAccessPolicy.denialMessage(current, "执行 " + toolName));
        }
        try {
          return dynamic.run(input, callContext);
        } catch (Exception error) {
          return ToolResult.error(error.getMessage() == null ? error.toString() : error.getMessage());
        }
      }
    }
    return ToolResult.error("Unknown tool: " + toolName);
  }

  /**
   * 把模式约束追加到仅用于本次请求的消息副本，不写回会话。
   */
  private List<ChatMessage> requestMessages(List<ChatMessage> messages) {
    List<ChatMessage> copy = new ArrayList<>(messages);
    if (mediaAttachmentResolver != null) {
      ToolContext resolveContext = toolContext;
      if (model.supportsImages()) resolveContext = resolveContext.withSupportsImages(true);
      copy = new ArrayList<>(mediaAttachmentResolver.resolve(copy, resolveContext));
    }
    ModeController mode = toolContext.modeController();
    if (mode == null) return copy;
    copy.add(new ChatMessage.SystemMessage(modeConstraint(mode.current(), toolContext.headless())));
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
      case ASK -> "当前是改前询问。可以改文件和跑命令。改文件仍先问路径，再确认 Diff。只有危险命令才询问。";
      case EDIT_TURN -> headless
          ? "当前是本轮允许编辑。可以改文件和跑命令。无头编辑已跳过 Diff 确认，落盘前仍复核磁盘内容。"
          : "当前是本轮允许编辑。可以改文件和跑命令。不再逐个问路径，仍确认每一次 Diff。";
      case ASK_ALL -> "当前是全部询问。改文件和跑命令都要先询问，并确认每一次 Diff。";
    };
  }

  private static final class TurnState {
    private List<ChatMessage> messages;
    private final String turnId;
    private int emptyRetries;
    private boolean resetRemainingAfterPlanConfirm;

    private TurnState(List<ChatMessage> messages, String turnId) {
      this.messages = messages;
      this.turnId = turnId;
    }
  }

  private static final class ToolBatchResult {
    private final List<ExecutedToolResult> executed = new ArrayList<>();
    private final List<ChatMessage.ToolResultMessage> pendingResults = new ArrayList<>();
    private boolean stoppedForUser;
    private boolean interrupted;
    private String planText;
    private String planCallId;
  }

  private record ExecutedToolResult(ToolCall call, ToolResult result) {
  }
}
