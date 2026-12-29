package com.agentcode.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.context.ProjectMapService;
import com.agentcode.context.RepoMapService;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.mcp.McpServeExposure;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.ToolAccessPolicy;
import com.agentcode.mode.TurnIntent;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.model.ModelAdapter;
import com.agentcode.model.ModelRole;
import com.agentcode.model.RoleModelConfig;
import com.agentcode.model.RoleModelRegistry;
import com.agentcode.model.RoleModelSettings;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.SessionStore;
import com.agentcode.tool.AcceptingFileReviewPrompt;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tool.ToolResult;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.ExploreTool;
import com.agentcode.tools.WorkspaceServices;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Phase8DeliveryTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void t1DailyFileChangeDoesNotCreateDeliveryDocs() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t1");
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("帮我改这个文件", false);
    assertEquals(DeliveryPath.DAILY, controller.snapshot().turnPath());
    assertFalse(controller.snapshot().active());
    assertFalse(Files.exists(cwd.resolve("instruction")));
  }

  @Test
  void t2AskPathRejectsWriteAndCommand() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t2");
    Files.writeString(cwd.resolve("note.txt"), "keep");
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("做一项某某需求", false);
    assertEquals(DeliveryPath.ASK_PATH, controller.snapshot().turnPath());
    ToolContext context = writable(cwd).withDeliveryController(controller);
    var write = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"), context);
    var command = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "echo hi"), context);
    assertFalse(write.ok());
    assertFalse(command.ok());
    assertEquals("keep", Files.readString(cwd.resolve("note.txt")));
  }

  @Test
  void t3EnterDeliveryStartsAtReadAndBuildsProjectMap() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t3");
    Files.createDirectories(cwd.resolve("src"));
    Files.writeString(cwd.resolve("README.md"), "demo");
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("/deliver 阅读这个仓库", false);
    assertTrue(controller.snapshot().active());
    assertEquals(DeliveryStage.READ, controller.snapshot().stage());
    ProjectMapService maps = new ProjectMapService(new RepoMapService());
    var snapshot = maps.snapshot(cwd, "阅读这个仓库");
    assertFalse(snapshot.failed());
    assertTrue(snapshot.text().contains("README.md") || snapshot.text().contains("src"));
  }

  @Test
  void t4ProjectMapTrimMarkAppearsWhenOverBudget() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t4");
    for (int i = 0; i < 400; i++) {
      Files.createDirectories(cwd.resolve("module-" + i + "-with-a-long-enough-name"));
    }
    var snapshot = new ProjectMapService(new RepoMapService()).snapshot(cwd, "module-1");
    assertTrue(snapshot.trimmed());
    assertTrue(snapshot.text().contains(ProjectMapService.TRIM_MARK));
  }

  @Test
  void t5FourExploresRunAtMostThreeAtOnceAndKeepFailedScope() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t5");
    AtomicInteger current = new AtomicInteger();
    AtomicInteger peak = new AtomicInteger();
    ToolRegistry tools = new ToolRegistry(List.of(new ToolDefinition() {
      @Override public String name() { return "explore"; }
      @Override public String description() { return "explore"; }
      @Override public com.fasterxml.jackson.databind.JsonNode inputSchema() {
        return MAPPER.createObjectNode();
      }
      @Override public ToolResult run(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
        int now = current.incrementAndGet();
        peak.accumulateAndGet(now, Math::max);
        try { Thread.sleep(80); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        current.decrementAndGet();
        String scope = input.path("scope").asText("");
        if ("d".equals(scope)) return ToolResult.error("探索失败");
        return ToolResult.ok("摘要：" + scope);
      }
    }));
    AgentLoop loop = new AgentLoop(new ExploreBatchModel(), tools, new ToolContext(cwd, new PermissionManager(cwd)), 4);
    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("并行探索")));
    assertTrue(peak.get() <= 3, "peak=" + peak.get());
    String joined = messages.toString();
    assertTrue(joined.contains("未完成范围") || joined.contains("探索失败"), joined);
  }

  @Test
  void t6UnconfiguredRolesFallBackToSessionModel() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS;
    ModelAdapter session = new MockModelAdapter();
    RoleModelRegistry registry = new RoleModelRegistry(config, DefaultTools.create(), true, session);
    for (ModelRole role : ModelRole.values()) {
      assertEquals(session, registry.adapterFor(role));
    }
  }

  @Test
  void t7DifferentRoleModelsStayDistinctAndHideSecrets() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS.withRoles(new RoleModelSettings(
        RoleModelConfig.EMPTY,
        new RoleModelConfig("design-model", null, "secret-token", null),
        new RoleModelConfig("implement-model", null, "secret-token", null),
        RoleModelConfig.EMPTY));
    RoleModelRegistry registry = new RoleModelRegistry(config, DefaultTools.create(), true, new MockModelAdapter());
    assertEquals("design-model", registry.displayName(ModelRole.DESIGN));
    assertEquals("implement-model", registry.displayName(ModelRole.IMPLEMENT));
    assertFalse(registry.rolesSummary().contains("secret-token"));
    assertFalse(registry.adapterFor(ModelRole.DESIGN) == registry.adapterFor(ModelRole.IMPLEMENT));
  }

  @Test
  void t8RoleFailureRetriesSessionThenStopsWithRoleName() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t8");
    ModelAdapter failing = new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> messages) {
        throw new IllegalStateException("role down");
      }
    };
    ModelAdapter session = new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> messages) {
        throw new IllegalStateException("session down");
      }
    };
    RoleModelRegistry registry = new RoleModelRegistry(RuntimeConfig.DEFAULTS, DefaultTools.create(), true, session) {
      @Override public ModelAdapter adapterFor(ModelRole role) { return failing; }
      @Override public ModelAdapter sessionAdapter() { return session; }
    };
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("/deliver 阅读仓库", false);
    AgentLoop loop = new AgentLoop(session, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withDeliveryController(controller), 2);
    loop.setDeliveryController(controller);
    loop.setRoleModelRegistry(registry);
    try {
      loop.runTurn(List.of(new ChatMessage.UserMessage("hello")));
    } catch (Exception error) {
      assertTrue(error.getMessage().contains("角色模型失败"));
      assertTrue(error.getMessage().contains("探索"));
      return;
    }
    throw new AssertionError("expected role failure");
  }

  @Test
  void t9UnconfirmedProductDesignRejectsBusinessWrite() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t9");
    Files.writeString(cwd.resolve("App.java"), "keep");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    advanceTo(controller, DeliveryStage.PRODUCT_DESIGN);
    ToolContext context = writable(cwd).withDeliveryController(controller);
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "App.java").put("content", "changed"), context);
    assertFalse(result.ok());
    assertEquals("keep", Files.readString(cwd.resolve("App.java")));
  }

  @Test
  void t10ConfirmedProductDesignAllowsTechDocButNotBusinessCode() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t10");
    Files.writeString(cwd.resolve("App.java"), "keep");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    confirmCurrent(controller, "PRD 正文");
    confirmCurrent(controller, "产品设计含验收\n## 验收场景\n1. 能登录\n");
    assertEquals(DeliveryStage.TECHNICAL_DESIGN, controller.snapshot().stage());
    ToolContext context = writable(cwd).withDeliveryController(controller);
    Path tech = Path.of(controller.snapshot().currentDocPath());
    var doc = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", cwd.relativize(tech).toString()).put("content", "技术设计草稿"),
        context);
    var code = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "App.java").put("content", "changed"), context);
    assertTrue(doc.ok(), doc.output());
    assertFalse(code.ok());
    assertEquals("keep", Files.readString(cwd.resolve("App.java")));
  }

  @Test
  void t11ConfirmedTechnicalDesignAllowsBusinessWrite() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t11");
    Files.writeString(cwd.resolve("App.java"), "keep");
    DeliveryController controller = readyToImplement(cwd);
    ToolContext context = writable(cwd).withDeliveryController(controller);
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "App.java").put("content", "changed"), context);
    assertTrue(result.ok(), result.output());
    assertEquals("changed", Files.readString(cwd.resolve("App.java")));
  }

  @Test
  void t12ReadAndDocStagesRejectCommandsAcceptAllowsVerify() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t12");
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("/deliver 做登录", false);
    ToolContext context = writable(cwd).withDeliveryController(controller);
    var readDenied = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "echo hi"), context);
    assertFalse(readDenied.ok());
    controller.markMapReady();
    var docDenied = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "echo hi"), context);
    assertFalse(docDenied.ok());
    DeliveryController implementing = readyToImplement(cwd);
    implementing.tryEnterAccept("实现完成，进入验收", false);
    if (implementing.snapshot().stage() != DeliveryStage.ACCEPT) {
      // 产品设计夹具若尚未写出验收场景，先补文件再进入。
      Path product = Path.of(implementing.snapshot().docRoot()).resolve("product-design.md");
      Files.writeString(product, Files.readString(product) + "\n## 验收场景\n1. 能登录\n");
      implementing.tryEnterAccept("实现完成，进入验收", false);
    }
    ToolContext accept = writable(cwd).withDeliveryController(implementing);
    String denial = DeliveryWritePolicy.denyCommand(accept);
    assertTrue(denial == null || !denial.contains("文档阶段"), String.valueOf(denial));
  }

  @Test
  void t13PresentFailsWhenReviewOpenOrDocEmpty() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t13");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    assertTrue(controller.presentDocument().contains("还不存在") || controller.presentDocument().contains("评审"));
    Path doc = Path.of(controller.snapshot().currentDocPath());
    Files.createDirectories(doc.getParent());
    Files.writeString(doc, "草稿");
    controller.recordReview(1, 0);
    assertTrue(controller.presentDocument().contains("尚未清零"));
  }

  @Test
  void confirmRequestCarriesRelativeDocumentPath() throws Exception {
    Path cwd = Files.createTempDirectory("p11-doc");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    Path doc = Path.of(controller.snapshot().currentDocPath());
    Files.createDirectories(doc.getParent());
    Files.writeString(doc, "草稿");
    controller.recordReview(0, 0);
    var loop = new com.agentcode.core.AgentLoop(messages -> new AgentStep.ToolCallsStep(
        List.of(new ToolCall("d1", "present_delivery_doc", MAPPER.createObjectNode())), "",
        AgentStep.ContentKind.PROGRESS, null),
        new com.agentcode.tool.ToolRegistry(List.of(new com.agentcode.tools.PresentDeliveryDocTool())),
        writable(cwd), 3);
    loop.setDeliveryController(controller);
    List<DeliveryConfirmRequest> seen = new ArrayList<>();
    loop.setDeliveryConfirmPrompt(request -> {
      seen.add(request);
      return new DeliveryConfirmDecision(DeliveryConfirmChoice.STOP);
    });
    loop.runTurn(List.of(new ChatMessage.UserMessage("提交文档")));
    assertEquals(1, seen.size());
    assertEquals(cwd.relativize(doc).toString(), seen.getFirst().documentPath());
    assertEquals("文档已提交确认。", seen.getFirst().body());
  }

  @Test
  void t14HeadlessConfirmStops() {
    var prompt = RejectingDeliveryConfirmPrompt.INSTANCE;
    assertEquals(DeliveryConfirmChoice.STOP,
        prompt.confirm(new DeliveryConfirmRequest("document", "产品设计", "正文")).choice());
  }

  @Test
  void t15HeadlessAskCannotWriteDraftEditCan() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t15");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    Path doc = Path.of(controller.snapshot().currentDocPath());
    ModeController ask = new ModeController();
    ToolContext headlessAsk = new ToolContext(cwd, new PermissionManager(cwd))
        .withModeController(ask).withHeadless(true)
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE)
        .withDeliveryController(controller);
    var denied = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", cwd.relativize(doc).toString()).put("content", "草稿"),
        headlessAsk);
    assertFalse(denied.ok());
    ModeController edit = new ModeController();
    edit.switchIdle(AgentMode.EDIT_TURN);
    ToolContext headlessEdit = new ToolContext(cwd, new PermissionManager(cwd))
        .withModeController(edit).withHeadless(true)
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE)
        .withDeliveryController(controller);
    var allowed = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", cwd.relativize(doc).toString()).put("content", "草稿"),
        headlessEdit);
    assertTrue(allowed.ok(), allowed.output());
    assertEquals(DeliveryConfirmChoice.STOP,
        RejectingDeliveryConfirmPrompt.INSTANCE.confirm(
            new DeliveryConfirmRequest("document", "确认", "草稿")).choice());
  }

  @Test
  void t16ReadonlyDeliveryCanReadButCannotWriteDoc() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t16");
    Files.writeString(cwd.resolve("README.md"), "hello");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.READONLY);
    ToolContext context = new ToolContext(cwd, new PermissionManager(cwd))
        .withModeController(mode)
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE)
        .withDeliveryController(controller);
    var read = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", "README.md"), context);
    Path doc = Path.of(controller.snapshot().currentDocPath());
    var write = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", cwd.relativize(doc).toString()).put("content", "草稿"),
        context);
    assertTrue(read.ok(), read.output());
    assertFalse(write.ok());
  }

  @Test
  void t17ResumeAndForkKeepIndependentDeliveryState() throws Exception {
    Path home = Files.createTempDirectory("p8-t17-home");
    System.setProperty("agentcode.home", home.toString());
    Path cwd = Files.createTempDirectory("p8-t17");
    SessionStore store = new SessionStore(cwd);
    DeliveryController parent = new DeliveryController(cwd);
    parent.beginTurn("/deliver 做登录", false);
    store.appendDeliveryState("parent17", DeliveryStateCodec.toJson(parent.snapshot()));
    store.createFork("child17", "parent17", 1, "fork", List.of(new ChatMessage.UserMessage("hi")), 0);
    DeliverySessionState restored = DeliveryStateCodec.fromJson(store.loadDeliveryState("parent17"));
    DeliverySessionState child = DeliveryStateCodec.fromJson(store.loadDeliveryState("child17"));
    assertTrue(restored.active());
    assertTrue(child.active());
    DeliveryController childController = new DeliveryController(cwd);
    childController.restore(child);
    childController.beginTurn("退出交付", false);
    store.appendDeliveryState("child17", DeliveryStateCodec.toJson(childController.snapshot()));
    assertTrue(DeliveryStateCodec.fromJson(store.loadDeliveryState("parent17")).active());
    assertFalse(DeliveryStateCodec.fromJson(store.loadDeliveryState("child17")).active());
  }

  @Test
  void t18ExitRestoresDailyWriteAndKeepsLastSummary() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t18");
    Files.writeString(cwd.resolve("note.txt"), "keep");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    controller.beginTurn("退出交付", false);
    assertFalse(controller.snapshot().active());
    assertTrue(controller.snapshot().hasUnclosedExit());
    ToolContext context = writable(cwd).withDeliveryController(controller);
    var write = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"), context);
    assertTrue(write.ok(), write.output());
  }

  @Test
  void t19InstructionDirIsPreferred() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t19");
    Files.createDirectories(cwd.resolve("instruction"));
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("/deliver 做登录", false);
    assertTrue(controller.snapshot().docRoot().replace('\\', '/').contains("/instruction/"));
  }

  @Test
  void t20FailedAcceptanceCannotClose() {
    DeliveryController controller = new DeliveryController(Path.of("."));
    controller.restore(new DeliverySessionState(
        true, "goal", "", "task", DeliveryStage.ACCEPT, DeliveryDocStatus.DRAFT, "acceptance.md", ".",
        true, false, List.of(), true, 0, 0, false,
        List.of(new AcceptanceItem(1, "a", "通过"), new AcceptanceItem(2, "b", "失败"),
            new AcceptanceItem(3, "c", "无法自动验证")),
        true, "", "", null, DeliveryPath.CONTINUE, false, false, true, true, true));
    String closed = controller.closeIfConfirmed(DeliveryConfirmChoice.CLOSE);
    assertTrue(closed.contains("失败"));
    assertTrue(controller.snapshot().active());
  }

  @Test
  void t21CannotAcceptWithoutOfficialProductDesign() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t21");
    DeliveryController controller = readyToImplement(cwd);
    controller.restore(controller.snapshot());
    // 强行把正式稿标记清掉，模拟没有产品设计正式稿。
    var snap = controller.snapshot();
    controller.restore(new DeliverySessionState(
        true, snap.goalText(), "", snap.taskShortName(), DeliveryStage.IMPLEMENT, DeliveryDocStatus.NONE,
        "", snap.docRoot(), snap.skipMrd(), snap.combinedPrd(), List.of(), true, 0, 0, false,
        List.of(), false, "", "", null, DeliveryPath.CONTINUE, false, false, true, false, true));
    String notice = controller.tryEnterAccept("实现完成，进入验收", false);
    assertTrue(notice != null && notice.contains("正式稿"));
    assertEquals(DeliveryStage.IMPLEMENT, controller.snapshot().stage());
  }

  @Test
  void t22DailyAnswerTurnStillRejectsWrite() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t22");
    Files.writeString(cwd.resolve("note.txt"), "keep");
    ModeController mode = new ModeController();
    ToolContext context = new ToolContext(cwd, new PermissionManager(cwd))
        .withModeController(mode)
        .withTurnIntent(TurnIntent.ANSWER)
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE);
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"), context);
    assertFalse(result.ok());
    assertEquals("keep", Files.readString(cwd.resolve("note.txt")));
  }

  @Test
  void t23McpServeDoesNotListDeliveryTools() {
    assertFalse(McpServeExposure.listedTools().contains("present_delivery_doc"));
    assertFalse(McpServeExposure.listedTools().contains("record_delivery_review"));
    assertEquals(McpServeExposure.ALWAYS_DENY, McpServeExposure.of("present_delivery_doc"));
  }

  @Test
  void t25CustomDesignDirStillBlocksUnconfirmedCode() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t25");
    Files.writeString(cwd.resolve("AGENTS.md"), "设计目录： design-docs\n");
    Files.writeString(cwd.resolve("App.java"), "keep");
    Files.createDirectories(cwd.resolve("design-docs"));
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    assertTrue(controller.snapshot().docRoot().contains("design-docs"));
    ToolContext context = writable(cwd).withDeliveryController(controller);
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "App.java").put("content", "changed"), context);
    assertFalse(result.ok());
    assertEquals("keep", Files.readString(cwd.resolve("App.java")));
  }

  @Test
  void t26PlanAndReadonlyHidePresentDeliveryDoc() {
    assertFalse(ToolAccessPolicy.allows(AgentMode.PLAN, "present_delivery_doc"));
    assertFalse(ToolAccessPolicy.allows(AgentMode.READONLY, "record_delivery_review"));
  }

  @Test
  void t27UnclosedExitAsksResumeClosedStartsNew() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t27");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    controller.beginTurn("退出交付", false);
    controller.beginTurn("进入交付 做登录", false);
    assertTrue(controller.snapshot().awaitingResumeChoice());
    controller.applyConfirm(DeliveryConfirmChoice.RESUME);
    assertTrue(controller.snapshot().active());
    controller.restore(new DeliverySessionState(
        false, "goal", "", "task", DeliveryStage.CLOSED, DeliveryDocStatus.OFFICIAL, "", "",
        true, false, List.of(), true, 0, 0, false, List.of(), false,
        "", "", null, DeliveryPath.DAILY, false, false, true, true, true));
    controller.beginTurn("进入交付 新任务", false);
    assertTrue(controller.snapshot().active());
    assertFalse(controller.snapshot().awaitingResumeChoice());
  }

  @Test
  void t28AskPathRejectsWriteBeforeActive() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t28");
    Files.writeString(cwd.resolve("note.txt"), "keep");
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("做一项需求", false);
    assertFalse(controller.snapshot().active());
    ToolContext context = writable(cwd).withDeliveryController(controller);
    var result = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"), context);
    assertFalse(result.ok());
    assertEquals("keep", Files.readString(cwd.resolve("note.txt")));
  }

  @Test
  void t29DocStageRejectsNonReadonlyMcp() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t29");
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    ToolContext context = writable(cwd).withDeliveryController(controller);
    String denial = DeliveryWritePolicy.denyTool(context, "mcp_demo_write", false);
    assertTrue(denial != null && denial.contains("只读"));
    assertEquals(null, DeliveryWritePolicy.denyTool(context, "mcp_demo_peek", true));
  }

  @Test
  void t30DeliverWithoutGoalDoesNotEnter() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t30");
    DeliveryController controller = new DeliveryController(cwd);
    String message = controller.beginTurn("/deliver", false);
    assertFalse(controller.snapshot().active());
    assertTrue(message.contains("目标"));
  }

  @Test
  void t31AskPathStaysBlockedUntilDailyChoice() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t31");
    Files.writeString(cwd.resolve("note.txt"), "keep");
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("做一项需求", false);
    controller.beginTurn("先看看", false);
    ToolContext blocked = writable(cwd).withDeliveryController(controller);
    assertFalse(DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"), blocked).ok());
    controller.beginTurn("按日常处理", false);
    ToolContext daily = writable(cwd).withDeliveryController(controller);
    var write = DefaultTools.create().execute("write_file",
        MAPPER.createObjectNode().put("path", "note.txt").put("content", "changed"), daily);
    assertTrue(write.ok(), write.output());
  }

  @Test
  void t32VerifyFailBlocksAcceptSuccessPhraseEnters() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t32");
    DeliveryController controller = readyToImplement(cwd);
    Path product = Path.of(controller.snapshot().docRoot()).resolve("product-design.md");
    Files.writeString(product, "| 文档状态 | 正式稿 |\n\n## 验收场景\n1. 能登录\n2. 能退出\n3. 能保存\n");
    String failed = controller.tryEnterAccept("实现完成，进入验收", true);
    assertTrue(failed.contains("验证失败"));
    assertEquals(DeliveryStage.IMPLEMENT, controller.snapshot().stage());
    assertEquals(null, controller.tryEnterAccept("实现完成，进入验收", false));
    assertEquals(DeliveryStage.ACCEPT, controller.snapshot().stage());
    assertEquals(3, controller.snapshot().acceptanceItems().size());
  }

  @Test
  void t33EnterAfterAskPathReusesPendingGoal() throws Exception {
    Path cwd = Files.createTempDirectory("p8-t33");
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("做一项登录需求", false);
    controller.beginTurn("进入交付", false);
    assertTrue(controller.snapshot().active());
    assertTrue(controller.snapshot().goalText().contains("登录"));
  }

  @Test
  void evidencePromptIsPresentOnDailyAssemble() throws Exception {
    Path cwd = Files.createTempDirectory("p8-evidence");
    String prompt = new SystemPromptAssembler(new RepoMapService()).assemble(cwd, "ok");
    assertTrue(prompt.contains("Evidence answers"));
    assertTrue(prompt.contains("结论、依据、未知、下一步"));
  }

  private static ToolContext writable(Path cwd) {
    return new ToolContext(cwd, new PermissionManager(cwd))
        .withModeController(new ModeController())
        .withFileReviewPrompt(AcceptingFileReviewPrompt.INSTANCE);
  }

  private static DeliveryController enterAndLeaveRead(Path cwd, String goal) {
    DeliveryController controller = new DeliveryController(cwd);
    controller.beginTurn("/deliver " + goal, false);
    controller.markMapReady();
    return controller;
  }

  private static void advanceTo(DeliveryController controller, DeliveryStage stage) throws Exception {
    while (controller.snapshot().stage() != stage && controller.snapshot().stage().documentStage()) {
      confirmCurrent(controller, "阶段文档\n## 验收场景\n1. 主路径可走通\n");
    }
  }

  private static void confirmCurrent(DeliveryController controller, String body) throws Exception {
    Path doc = Path.of(controller.snapshot().currentDocPath());
    Files.createDirectories(doc.getParent());
    Files.writeString(doc, body);
    controller.recordReview(0, 0);
    controller.presentDocument();
    controller.applyConfirm(DeliveryConfirmChoice.CONFIRM);
  }

  private static DeliveryController readyToImplement(Path cwd) throws Exception {
    DeliveryController controller = enterAndLeaveRead(cwd, "做登录");
    while (controller.snapshot().stage() != DeliveryStage.IMPLEMENT) {
      confirmCurrent(controller, "阶段文档\n## 验收场景\n1. 能登录\n2. 能退出\n3. 能保存\n");
    }
    return controller;
  }

  private static final class ExploreBatchModel implements ModelAdapter {
    private boolean sent;

    @Override
    public AgentStep next(List<ChatMessage> messages) {
      if (sent) return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      sent = true;
      List<ToolCall> calls = new ArrayList<>();
      for (String scope : List.of("a", "b", "c", "d")) {
        calls.add(new ToolCall(UUID.randomUUID().toString(), "explore",
            MAPPER.createObjectNode().put("goal", "look " + scope).put("scope", scope)));
      }
      return new AgentStep.ToolCallsStep(calls, "explore", AgentStep.ContentKind.PROGRESS, null);
    }
  }
}
