package com.agentcode.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.config.ConfigLoader;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.ChatMessage;
import com.agentcode.fs.PathRuleService;
import com.agentcode.mode.AgentMode;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.FileReviewPrompt;
import com.agentcode.tool.RejectingFileReviewPrompt;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 执行一轮无头任务：装配失败关闭提示，跑同一套循环，再写出结果和退出码。
 *
 * <p>不打开交互输入，也不跑回合后反思。进度和会话编号写到标准错误。
 */
final class HeadlessRunner {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final AtomicReference<AgentLoop> CURRENT_LOOP = new AtomicReference<>();

  private HeadlessRunner() {
  }

  record Outcome(int exitCode, String stdout, String stderr, String sessionId) {
  }

  static Outcome run(Path cwd, boolean mock, HeadlessLaunch.Parsed parsed, int maxSteps) throws Exception {
    return run(cwd, ConfigLoader.CliOverrides.NONE, mock, parsed, maxSteps, null, null);
  }

  static Outcome run(
      Path cwd,
      ConfigLoader.CliOverrides overrides,
      boolean mock,
      HeadlessLaunch.Parsed parsed,
      int maxSteps,
      String resumeTarget,
      String forkTarget
  ) throws Exception {
    RuntimeAssembler.AssembledRuntime runtime = RuntimeAssembler.assemble(cwd, overrides, mock);
    return run(runtime, runtime.model(), parsed, maxSteps, resumeTarget, forkTarget);
  }

  static Outcome run(Path cwd, ModelAdapter model, HeadlessLaunch.Parsed parsed, int maxSteps) throws Exception {
    RuntimeAssembler.AssembledRuntime runtime = RuntimeAssembler.assemble(
        cwd, ConfigLoader.CliOverrides.NONE, true);
    return run(runtime, model, parsed, maxSteps, null, null);
  }

  static Outcome run(
      RuntimeAssembler.AssembledRuntime runtime,
      ModelAdapter model,
      HeadlessLaunch.Parsed parsed,
      int maxSteps,
      String resumeTarget,
      String forkTarget
  ) throws Exception {
    ByteArrayOutputStream errBuffer = new ByteArrayOutputStream();
    PrintStream err = new PrintStream(errBuffer, true, StandardCharsets.UTF_8);
    TurnReport report = new TurnReport();
    TestRunStore tests = new TestRunStore();
    CliSession session = new CliSession(runtime.cwd(), runtime.permissions(), null, runtime.promptAssembler());
    session.quiet = true;
    session.experience = null;
    session.cleanupExpiredSessions();
    try {
      session.resumeOrFork(resumeTarget, forkTarget, true);
    } catch (Exception error) {
      String message = error.getMessage() == null ? error.toString() : error.getMessage();
      err.println(message);
      String stdout = formatStdout(parsed.outputFormat(), message, session.sessionId,
          HeadlessExit.RUNTIME.code(), report, tests);
      return new Outcome(HeadlessExit.RUNTIME.code(), stdout, errBuffer.toString(StandardCharsets.UTF_8),
          session.sessionId);
    }
    Path workspace;
    try {
      workspace = session.bindWorkspaceIfNeeded();
    } catch (Exception error) {
      String message = error.getMessage() == null ? error.toString() : error.getMessage();
      err.println(message);
      String stdout = formatStdout(parsed.outputFormat(), message, session.sessionId,
          HeadlessExit.RUNTIME.code(), report, tests);
      return new Outcome(HeadlessExit.RUNTIME.code(), stdout, errBuffer.toString(StandardCharsets.UTF_8),
          session.sessionId);
    }
    if (parsed.mode() != null) {
      session.mode.switchIdle(parsed.mode());
    }
    session.persistMode();

    FileReviewPrompt reviewPrompt = session.mode.current() == AgentMode.EDIT_TURN
        ? new AcceptingHeadlessFileReviewPrompt(report)
        : RejectingFileReviewPrompt.INSTANCE;
    HeadlessPlanConfirmPrompt planPrompt = new HeadlessPlanConfirmPrompt(report);
    HeadlessDeliveryConfirmPrompt deliveryPrompt = new HeadlessDeliveryConfirmPrompt(report);
    PermissionManager permissions = session.permissions.rebind(
        workspace,
        new DenyingPermissionPrompt(report),
        session.mode,
        new DenyingCommandApprovalPrompt(report),
        session.networkGrants).withHeadless(true);
    // 无头改前询问仍失败关闭；无头本轮允许编辑可与交互一致，沙箱能关住的命令直接跑。
    permissions = permissions.withAllowSandboxAutoApprove(
        session.mode.current() == AgentMode.EDIT_TURN);
    session.permissions = permissions;
    session.mode.bindPermissions(permissions);

    PathRuleService rules = PathRuleService.defaultFor(workspace);
    rules.reload(workspace);
    boolean ignoreInvalid = rules.enabled() && !rules.snapshot().valid();
    if (ignoreInvalid) {
      err.println(rules.invalidMessage());
    }
    writeMcpFailures(runtime, workspace, err);

    session.restoreDelivery();
    // 测试会注入自定义适配器。角色登记表必须跟着这次会话模型走，不能继续用装配时的 Mock。
    com.agentcode.model.RoleModelRegistry roleModels = runtime.roleModels();
    if (model != runtime.model()) {
      roleModels = new com.agentcode.model.RoleModelRegistry(
          runtime.config(), runtime.tools(), true, model);
      com.agentcode.tools.ExploreTool.bindModel(
          runtime.tools(), roleModels.exploreAdapter());
    }
    session.roleModels = roleModels;
    session.projectMapService = runtime.projectMapService();
    session.loop = new AgentLoop(
        model,
        runtime.tools(),
        new ToolContext(workspace, permissions)
            .withFileReviewPrompt(reviewPrompt)
            .withModeController(session.mode)
            .withPathRuleService(rules)
            .withSecretReadPrompt(new DenyingSecretReadPrompt(report))
            .withHeadless(true)
            .withTestRunStore(tests)
            .withSupportsImages(model.supportsImages())
            .withDeliveryController(session.delivery),
        maxSteps,
        new HeadlessAgentListener(err),
        runtime.config().contextWindow());
    session.loop.setTestRunStore(tests);
    session.loop.setHookService(new com.agentcode.hooks.HookService());
    session.loop.setMediaAttachmentResolver(new com.agentcode.tools.MediaAttachmentResolver());
    com.agentcode.tools.ExploreTool.bindMaxSteps(runtime.tools(), maxSteps);
    session.loop.setCheckpointService(runtime.checkpointService());
    session.loop.setPlanConfirmPrompt(planPrompt);
    session.loop.setDeliveryController(session.delivery);
    session.loop.setDeliveryConfirmPrompt(deliveryPrompt);
    session.loop.setRoleModelRegistry(roleModels);
    session.loop.setProjectMapService(runtime.projectMapService());
    session.loop.setPromptAssembler(runtime.promptAssembler());
    session.loop.setRepoMapService(runtime.repoMapService());
    session.loop.setSymbolIndexService(runtime.symbolIndexService());
    session.loop.setSessionMcpCatalog(runtime.mcpCatalog());
    session.loop.setSessionStrategyState(session.strategy);
    session.loop.setVerifyAfterEdit(true);
    session.loop.setSessionEditTracker(session.editTracker);
    session.loop.setEvidenceLedger(session.evidenceLedger);
    session.loop.setEffortSettings(runtime.config().reasoningEffort(), session.effortFallback);
    session.loop.setResponseSurface(com.agentcode.instructions.ResponseSurface.TEXT);
    session.loop.setTurnMetricsRecorder(session.turnMetrics);

    err.println("sessionId: " + session.sessionId);
    if (resumeTarget != null && !resumeTarget.isBlank() && session.strategy != null) {
      String turnNotice = session.strategy.noticeForUpcomingTurn().display();
      if (!turnNotice.isBlank()) err.println(turnNotice);
    }
    session.mode.beginTurn();
    session.messages.add(new ChatMessage.UserMessage(parsed.task()));
    int exitCode = HeadlessExit.OK.code();
    session.loop.resetCancellation();
    CURRENT_LOOP.set(session.loop);
    installInterruptHandler(session.loop);
    try {
      session.messages = session.loop.runTurn(session.messages);
    } catch (Exception error) {
      var failure = com.agentcode.core.TurnFailureText.from(error, runtime.config().authToken());
      err.println(failure.reason());
      err.println(failure.nextStep());
      exitCode = HeadlessExit.RUNTIME.code();
    } finally {
      CURRENT_LOOP.compareAndSet(session.loop, null);
      session.mode.endTurn();
      session.persistMode();
      session.save();
    }

    String result = finalText(session.messages, planPrompt.lastPlanText());
    if (contains(session.messages, "(Interrupted)")
        || contains(session.messages, "Reached maximum tool step limit")
        || contains(session.messages, "本轮达到步数上限")
        || contains(session.messages, "(Internal error: model returned null response)")
        || contains(session.messages, "Model returned an empty response.")
        || session.loop.hookLoadFailed()
        || ignoreInvalid) {
      exitCode = HeadlessExit.RUNTIME.code();
    }
    String stdout = formatStdout(parsed.outputFormat(), result, session.sessionId, exitCode, report, tests,
        session.turnMetrics == null ? null : session.turnMetrics.latest());
    return new Outcome(exitCode, stdout, errBuffer.toString(StandardCharsets.UTF_8), session.sessionId);
  }

  /** 测试和 Ctrl+C 共用：只取消当前无头循环，不打断线程。 */
  static void cancelCurrent() {
    AgentLoop loop = CURRENT_LOOP.get();
    if (loop != null) loop.cancel();
  }

  /** Ctrl+C 只置取消标记，等循环自己停在安全点并留下 Interrupted。 */
  private static void installInterruptHandler(AgentLoop loop) {
    try {
      sun.misc.Signal.handle(new sun.misc.Signal("INT"), signal -> loop.cancel());
    } catch (Throwable ignored) {
      // 当前运行时不支持信号时，仍可靠进程退出结束本轮。
    }
  }

  private static void writeMcpFailures(RuntimeAssembler.AssembledRuntime runtime, Path workspace, PrintStream err) {
    if (runtime.mcpCatalog() == null) return;
    var status = runtime.mcpCatalog().statusFor(workspace);
    if (status == null) return;
    status.errors().forEach(error -> err.println("[mcp] " + error));
    status.statuses().stream()
        .filter(server -> server != null && !server.ok())
        .forEach(server -> err.println("[mcp] " + server.name() + ": " + server.error()));
  }

  private static String finalText(List<ChatMessage> messages, String planText) {
    String text = messages.stream()
        .filter(ChatMessage.AssistantMessage.class::isInstance)
        .map(ChatMessage.AssistantMessage.class::cast)
        .map(ChatMessage.AssistantMessage::content)
        .filter(content -> content != null && !content.isBlank())
        .reduce((first, second) -> second)
        .orElse("");
    if (planText != null && !planText.isBlank() && !text.contains(planText)) {
      return text.isBlank() ? planText : text + "\n" + planText;
    }
    return text;
  }

  private static boolean contains(List<ChatMessage> messages, String needle) {
    return messages.stream()
        .filter(ChatMessage.AssistantMessage.class::isInstance)
        .map(ChatMessage.AssistantMessage.class::cast)
        .anyMatch(message -> message.content() != null && message.content().contains(needle));
  }

  private static String formatStdout(HeadlessLaunch.OutputFormat format, String result, String sessionId,
      int exitCode, TurnReport report, TestRunStore tests) throws Exception {
    return formatStdout(format, result, sessionId, exitCode, report, tests, null);
  }

  private static String formatStdout(
      HeadlessLaunch.OutputFormat format,
      String result,
      String sessionId,
      int exitCode,
      TurnReport report,
      TestRunStore tests,
      com.agentcode.evaluation.TurnMetrics metrics
  ) throws Exception {
    if (format == HeadlessLaunch.OutputFormat.JSON) {
      ObjectNode json = MAPPER.createObjectNode();
      json.put("result", result);
      json.put("sessionId", sessionId);
      json.put("isError", exitCode != 0);
      ArrayNode denied = json.putArray("deniedActions");
      for (TurnReport.DeniedAction action : report.deniedActions()) {
        ObjectNode item = denied.addObject();
        item.put("action", action.action());
        item.put("reason", action.reason());
        item.put("nextStep", action.nextStep());
      }
      ArrayNode testItems = json.putArray("tests");
      if (tests != null) {
        for (TestRunResult item : tests.thisTurn()) {
          ObjectNode node = testItems.addObject();
          node.put("command", item.command());
          node.put("passed", item.passed());
          node.put("exitCode", item.exitCode());
          node.put("summary", item.summary());
        }
      }
      json.put("skippedDiffReview", report.skippedDiffReview());
      json.set("metrics", MAPPER.valueToTree(metrics));
      return MAPPER.writeValueAsString(json);
    }
    StringBuilder out = new StringBuilder(result == null ? "" : result);
    if (!report.deniedActions().isEmpty()) {
      if (!out.isEmpty()) out.append('\n');
      out.append("本轮有操作被拒绝：");
      for (TurnReport.DeniedAction action : report.deniedActions()) {
        out.append('\n').append("- ").append(action.action()).append("：")
            .append(action.reason()).append(action.nextStep());
      }
    }
    if (report.skippedDiffReview()) {
      if (!out.isEmpty()) out.append('\n');
      out.append("无头编辑已跳过 Diff 确认");
    }
    return out.toString();
  }
}
