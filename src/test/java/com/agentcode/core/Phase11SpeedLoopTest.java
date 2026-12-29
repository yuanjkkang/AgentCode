package com.agentcode.core;

import static org.junit.jupiter.api.Assertions.*;

import com.agentcode.config.ReasoningEffort;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.evaluation.TurnMetrics;
import com.agentcode.evaluation.TurnMetricsRecorder;
import com.agentcode.evaluation.TurnMetricsStore;
import com.agentcode.fs.SecretReadDecision;
import com.agentcode.hooks.HookService;
import com.agentcode.instructions.ResponseSurface;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.TurnIntent;
import com.agentcode.model.FallbackModelAdapter;
import com.agentcode.model.ModelAdapter;
import com.agentcode.model.ModelCallOptions;
import com.agentcode.model.RoleModelConfig;
import com.agentcode.model.RoleModelRegistry;
import com.agentcode.model.RoleModelSettings;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.EvidenceLedger;
import com.agentcode.subagent.SubagentRunner;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tool.ToolResult;
import com.agentcode.tool.ToolResultDetails;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.ExploreTool;
import com.agentcode.tools.GrepFilesTool;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Phase11SpeedLoopTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  @TempDir Path temp;
  private Path cwd;
  private Path sessions;
  private ToolContext context;
  private EvidenceLedger ledger;
  private final Recorder recorder = new Recorder();

  @BeforeEach
  void setUp() throws Exception {
    cwd = Files.createDirectories(temp.resolve("ws"));
    sessions = Files.createDirectories(temp.resolve("sessions"));
    context = new ToolContext(cwd, new PermissionManager(cwd));
    ledger = EvidenceLedger.load(sessions, "s1", cwd);
  }

  /** 依次返回给定批次，之后给出最终回答，并记录每次收到的调用选项。 */
  private static final class Script implements ModelAdapter {
    final List<List<ToolCall>> batches;
    final List<ModelCallOptions> options = new CopyOnWriteArrayList<>();
    final List<List<ChatMessage>> requests = new CopyOnWriteArrayList<>();
    ProviderUsage usage;
    boolean fail;

    Script(ToolCall... calls) { batches = calls.length == 0 ? List.of() : List.of(List.of(calls)); }

    @Override public AgentStep next(List<ChatMessage> messages) {
      return next(messages, null, List.of(), ModelCallOptions.NONE);
    }

    @Override
    public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener, List<ToolDefinition> tools,
        ModelCallOptions opts) {
      options.add(opts);
      requests.add(messages);
      if (fail) throw new IllegalStateException("模型不可用");
      int i = requests.size() - 1;
      if (i < batches.size()) {
        return new AgentStep.ToolCallsStep(batches.get(i), "", AgentStep.ContentKind.PROGRESS, usage);
      }
      return new AgentStep.AssistantStep("完成", AgentStep.Kind.FINAL, usage);
    }
  }

  private interface Body { ToolResult run(String id, JsonNode input, ToolContext context) throws Exception; }

  private static ToolDefinition probe(String name, boolean parallel, Body body) {
    return new ToolDefinition() {
      @Override public String name() { return name; }
      @Override public String description() { return name; }
      @Override public JsonNode inputSchema() { return MAPPER.createObjectNode(); }
      @Override public boolean canRunInParallel(JsonNode input, ToolContext ctx) { return parallel; }
      @Override public ToolResult run(JsonNode input, ToolContext ctx) throws Exception {
        return body.run(input.path("id").asText(), input, ctx);
      }
    };
  }

  private static ToolCall call(String id, String tool) {
    return new ToolCall(id, tool, MAPPER.createObjectNode().put("id", id));
  }

  private static ToolCall read(String id, String path) {
    return new ToolCall(id, "read_file", MAPPER.createObjectNode().put("path", path));
  }

  private static ToolCall grep(String id, String pattern, boolean withContext) {
    ObjectNode input = MAPPER.createObjectNode().put("pattern", pattern);
    if (withContext) input.put("withContext", true);
    return new ToolCall(id, "grep_files", input);
  }

  private static ToolCall explore(String id) {
    return new ToolCall(id, "explore", MAPPER.createObjectNode().put("goal", "查找保存逻辑 " + id));
  }

  private static List<ChatMessage> ask(String text) { return List.of(new ChatMessage.UserMessage(text)); }

  private AgentLoop loop(ModelAdapter model, ToolRegistry tools) {
    AgentLoop loop = new AgentLoop(model, tools, context, 6, recorder, 200_000);
    loop.setEvidenceLedger(ledger);
    return loop;
  }

  private static List<String> resultIds(List<ChatMessage> messages) {
    return messages.stream().filter(m -> m instanceof ChatMessage.ToolResultMessage)
        .map(m -> ((ChatMessage.ToolResultMessage) m).toolUseId()).toList();
  }

  private static String output(List<ChatMessage> messages, String id) {
    return messages.stream().filter(m -> m instanceof ChatMessage.ToolResultMessage r && r.toolUseId().equals(id))
        .map(m -> ((ChatMessage.ToolResultMessage) m).content()).findFirst().orElse("");
  }

  private static final class Recorder implements AgentLoopListener {
    final List<String> events = new CopyOnWriteArrayList<>();
    final List<String> notices = new CopyOnWriteArrayList<>();
    final List<String> reads = new CopyOnWriteArrayList<>();
    final List<String> activity = new CopyOnWriteArrayList<>();
    final List<Thread> threads = new CopyOnWriteArrayList<>();
    @Override public void onToolStart(String tool, JsonNode input) {
      events.add("start:" + input.path("id").asText());
      threads.add(Thread.currentThread());
    }
    @Override public void onToolResult(String tool, String output, boolean error) {
      events.add("end:" + output);
      threads.add(Thread.currentThread());
    }
    @Override public void onTurnActivity(String phase, String detail, int calls, long elapsed) { activity.add(detail); }
    @Override public void onModelNotice(String message) { notices.add(message); threads.add(Thread.currentThread()); }
    @Override public void onContextRead(List<String> paths) { reads.addAll(paths); }
  }

  @Test
  void t1ConstraintsGoToFrontOfRequestOnly() throws Exception {
    context = context.withModeController(new ModeController());
    Script merged = new Script();
    List<ChatMessage> result = loop(merged, DefaultTools.create())
        .runTurn(List.of(new ChatMessage.SystemMessage("sys"), new ChatMessage.UserMessage("处理一下")));
    List<ChatMessage> request = merged.requests.getFirst();
    assertTrue(((ChatMessage.SystemMessage) request.getFirst()).content().startsWith("sys\n\n## Current constraints\n"));
    assertInstanceOf(ChatMessage.UserMessage.class, request.getLast());
    assertEquals("sys", ((ChatMessage.SystemMessage) result.getFirst()).content());

    Script inserted = new Script();
    result = loop(inserted, DefaultTools.create()).runTurn(ask("处理一下"));
    assertInstanceOf(ChatMessage.SystemMessage.class, inserted.requests.getFirst().getFirst());
    assertTrue(result.stream().noneMatch(m -> m instanceof ChatMessage.SystemMessage));
  }

  @Test
  void t5ContextUpgradesEvidence() throws Exception {
    Files.writeString(cwd.resolve("a.txt"), "alpha\nnext\n");
    Files.writeString(cwd.resolve("b.txt"), "beta\nnext\n");
    List<ChatMessage> result = loop(new Script(grep("1", "alpha", false), grep("2", "alpha", true),
        grep("3", "beta", false)), DefaultTools.create()).runTurn(ask("处理一下"));
    assertFalse(output(result, "2").startsWith("本轮已经搜过"));
    assertTrue(ledger.hasBehaviorEvidence(cwd, "a.txt"));
    assertTrue(ledger.hasOnlySearchEvidence(cwd, "b.txt"));
    assertEquals(List.of("a.txt"), recorder.reads);
  }

  @Test
  void t5ReplacedOrOverwrittenContextIsNotUpgraded() throws Exception {
    Files.writeString(cwd.resolve("a.txt"), "alpha\n");
    ToolResultDetails details = new ToolResultDetails(List.of("a.txt"));
    ToolDefinition huge = probe("grep_files", true, (id, in, ctx) ->
        ToolResult.ok("a.txt:1: alpha\n" + "x".repeat(60_000)).withDetails(details));
    loop(new Script(grep("1", "alpha", true)), new ToolRegistry(List.of(huge))).runTurn(ask("处理一下"));
    assertFalse(ledger.hasBehaviorEvidence(cwd, "a.txt"));

    ToolRegistry tools = new ToolRegistry(List.of(new GrepFilesTool(),
        probe("write_file", false, (id, in, ctx) -> ToolResult.ok("written"))));
    loop(new Script(grep("1", "alpha", true), call("2", "write_file")), tools).runTurn(ask("处理一下"));
    assertFalse(ledger.hasBehaviorEvidence(cwd, "a.txt"));
    assertTrue(recorder.reads.isEmpty());
  }

  @Test
  void t5SubagentReportsContextReads() throws Exception {
    Files.writeString(cwd.resolve("a.txt"), "alpha\nnext\n");
    ToolRegistry tools = DefaultTools.create();
    tools.addTools(List.of(new ExploreTool(new SubagentRunner(new Script(grep("c1", "alpha", true)), 6))));
    List<ChatMessage> result = loop(new Script(explore("1")), tools).runTurn(ask("处理一下"));
    assertTrue(output(result, "1").contains("已读路径：\n- a.txt"), output(result, "1"));
    assertTrue(ledger.hasBehaviorEvidence(cwd, "a.txt"));
  }

  @Test
  void t6RunsAtMostFourInParallelAndKeepsOrder() throws Exception {
    AtomicInteger active = new AtomicInteger();
    AtomicInteger peak = new AtomicInteger();
    CountDownLatch firstFour = new CountDownLatch(4);
    ToolDefinition tool = probe("probe", true, (id, in, ctx) -> {
      peak.accumulateAndGet(active.incrementAndGet(), Math::max);
      firstFour.countDown();
      firstFour.await(5, TimeUnit.SECONDS);
      Thread.sleep("1".equals(id) ? 80 : 10);
      active.decrementAndGet();
      return ToolResult.ok(id);
    });
    ToolCall[] calls = new ToolCall[6];
    for (int i = 0; i < 6; i++) calls[i] = call(String.valueOf(i + 1), "probe");
    List<ChatMessage> result = loop(new Script(calls), new ToolRegistry(List.of(tool))).runTurn(ask("处理一下"));
    assertEquals(4, peak.get());
    assertEquals(List.of("1", "2", "3", "4", "5", "6"), resultIds(result));
    List<String> expected = new ArrayList<>();
    for (int i = 1; i <= 6; i++) expected.addAll(List.of("start:" + i, "end:" + i));
    assertEquals(expected, recorder.events);
    assertTrue(recorder.activity.contains("6 个并行工具"));
    assertTrue(recorder.threads.stream().allMatch(t -> t == Thread.currentThread()));
  }

  @Test
  void t6WriteSplitsSegments() throws Exception {
    List<String> order = new CopyOnWriteArrayList<>();
    ToolDefinition reader = probe("probe", true, (id, in, ctx) -> {
      Thread.sleep(20);
      order.add(id);
      return ToolResult.ok(id);
    });
    ToolDefinition writer = probe("write_file", false, (id, in, ctx) -> { order.add(id); return ToolResult.ok(id); });
    loop(new Script(call("a", "probe"), call("b", "probe"), call("w", "write_file"),
        call("c", "probe"), call("d", "probe")), new ToolRegistry(List.of(reader, writer))).runTurn(ask("处理一下"));
    assertEquals("w", order.get(2));
    assertEquals(Set.of("a", "b"), Set.copyOf(order.subList(0, 2)));
  }

  @Test
  void t6SensitiveAndHookedCallsStaySerial() throws Exception {
    Files.writeString(cwd.resolve(".npmrc"), "registry=https://registry.example.test\n");
    Files.writeString(cwd.resolve("a.txt"), "a");
    List<Thread> asked = new CopyOnWriteArrayList<>();
    context = context.withSecretReadPrompt(request -> {
      asked.add(Thread.currentThread());
      return SecretReadDecision.deny();
    });
    loop(new Script(read("1", "a.txt"), read("2", ".npmrc")), DefaultTools.create()).runTurn(ask("处理一下"));
    assertEquals(List.of(Thread.currentThread()), asked);
    assertTrue(recorder.activity.stream().noneMatch(a -> a.contains("并行")));

    Files.createDirectories(cwd.resolve(".agentcode/hooks"));
    Path script = Files.writeString(cwd.resolve(".agentcode/hooks/ok.sh"), "#!/bin/sh\nexit 0\n");
    script.toFile().setExecutable(true);
    Files.writeString(cwd.resolve(".agentcode/hooks.json"),
        "{\"hooks\":{\"PreToolUse\":[{\"match\":\"probe\",\"command\":\".agentcode/hooks/ok.sh\"}]}}");
    HookService hooks = new HookService();
    hooks.load(cwd);
    assertTrue(hooks.hasToolHooks("probe"), hooks.loadError());
    List<Thread> ran = new CopyOnWriteArrayList<>();
    ToolDefinition tool = probe("probe", true, (id, in, ctx) -> { ran.add(Thread.currentThread()); return ToolResult.ok(id); });
    AgentLoop loop = loop(new Script(call("1", "probe"), call("2", "probe")), new ToolRegistry(List.of(tool)));
    loop.setHookService(hooks);
    loop.runTurn(ask("处理一下"));
    assertEquals(List.of(Thread.currentThread(), Thread.currentThread()), ran);
  }

  @Test
  void t6FailureIsIsolatedAndCancelDropsBatch() throws Exception {
    ToolDefinition tool = probe("probe", true, (id, in, ctx) -> {
      if ("2".equals(id)) throw new IllegalStateException("坏了");
      return ToolResult.ok("ok" + id);
    });
    List<ChatMessage> result = loop(new Script(call("1", "probe"), call("2", "probe"), call("3", "probe")),
        new ToolRegistry(List.of(tool))).runTurn(ask("处理一下"));
    assertEquals("ok1", output(result, "1"));
    assertTrue(output(result, "2").contains("坏了"));
    assertEquals("ok3", output(result, "3"));

    AgentLoop[] holder = new AgentLoop[1];
    AtomicInteger started = new AtomicInteger();
    CountDownLatch gate = new CountDownLatch(4);
    ToolDefinition slow = probe("probe", true, (id, in, ctx) -> {
      started.incrementAndGet();
      gate.countDown();
      gate.await(5, TimeUnit.SECONDS);
      holder[0].cancel();
      return ToolResult.ok(id);
    });
    ToolCall[] calls = new ToolCall[6];
    for (int i = 0; i < 6; i++) calls[i] = call(String.valueOf(i), "probe");
    holder[0] = loop(new Script(calls), new ToolRegistry(List.of(slow)));
    result = holder[0].runTurn(ask("处理一下"));
    assertEquals(4, started.get());
    assertTrue(resultIds(result).isEmpty());
    assertEquals("(Interrupted)", ((ChatMessage.AssistantMessage) result.getLast()).content());
  }

  private List<String> searchOutputs(boolean parallel, AtomicInteger scans) throws Exception {
    GrepFilesTool real = new GrepFilesTool();
    ToolDefinition counting = probe("grep_files", parallel, (id, in, ctx) -> {
      scans.incrementAndGet();
      return real.run(in, ctx);
    });
    List<ChatMessage> result = loop(new Script(grep("1", "alpha", false), grep("2", "alpha", false),
        grep("3", "none1", false), grep("4", "none2", false), grep("5", "none3", false),
        grep("6", "none4", false), grep("7", "alpha", false)), new ToolRegistry(List.of(counting)))
        .runTurn(ask("处理一下"));
    return result.stream().filter(m -> m instanceof ChatMessage.ToolResultMessage)
        .map(m -> ((ChatMessage.ToolResultMessage) m).content()).toList();
  }

  @Test
  void t7ParallelSearchMatchesSerial() throws Exception {
    Files.writeString(cwd.resolve("a.txt"), "alpha\n");
    AtomicInteger serialScans = new AtomicInteger();
    AtomicInteger parallelScans = new AtomicInteger();
    List<String> serial = searchOutputs(false, serialScans);
    List<String> parallel = searchOutputs(true, parallelScans);
    assertEquals(serial, parallel);
    assertTrue(parallel.get(1).startsWith("本轮已经搜过"));
    assertTrue(parallel.get(5).startsWith("连续 3 次"));
    assertTrue(parallel.get(6).startsWith("本轮已经搜过"));
    assertEquals(4, serialScans.get());
    // 只有被上限拒绝的那次是多算的，重复搜索不会重算。
    assertEquals(5, parallelScans.get());
  }

  private ReasoningEffort effortFor(ReasoningEffort configured, String task) throws Exception {
    Script model = new Script();
    AgentLoop loop = loop(model, DefaultTools.create());
    if (configured != null) loop.setEffortSettings(configured, null);
    loop.runTurn(ask(task));
    return model.options.getFirst().effort();
  }

  @Test
  void t8AutoEffortFollowsTask() throws Exception {
    assertEquals(ReasoningEffort.LOW, effortFor(ReasoningEffort.AUTO, "登录流程是怎样的？"));
    assertEquals(ReasoningEffort.DEFAULT, effortFor(ReasoningEffort.AUTO, "请修复登录失败的问题"));
    assertEquals(ReasoningEffort.HIGH, effortFor(ReasoningEffort.HIGH, "登录流程是怎样的？"));
    assertEquals(ReasoningEffort.DEFAULT, effortFor(null, "登录流程是怎样的？"));
    assertEquals(ReasoningEffort.LOW, EffortPolicy.resolve(ReasoningEffort.AUTO, "x", TurnIntent.ANSWER, AgentMode.ASK, false));
    assertEquals(ReasoningEffort.DEFAULT, EffortPolicy.resolve(ReasoningEffort.AUTO, "x", TurnIntent.ANSWER, AgentMode.PLAN, false));
    assertEquals(ReasoningEffort.DEFAULT, EffortPolicy.resolve(ReasoningEffort.AUTO, "x", TurnIntent.ANSWER, AgentMode.ASK, true));
  }

  @Test
  void t9ExploreFallsBackAndSharesScope() throws Exception {
    Files.writeString(cwd.resolve("a.txt"), "a");
    ModelAdapter session = new Script();
    assertSame(session, new RoleModelRegistry(RuntimeConfig.DEFAULTS, DefaultTools.create(), true, session).exploreAdapter());
    RuntimeConfig configured = RuntimeConfig.DEFAULTS.withRoles(
        RoleModelSettings.NONE.withExplore(new RoleModelConfig("fast", null, null, null)));
    RoleModelRegistry roles = new RoleModelRegistry(configured, DefaultTools.create(), true, session);
    assertInstanceOf(FallbackModelAdapter.class, roles.exploreAdapter());
    assertSame(roles.exploreAdapter(), roles.exploreAdapter());

    Script broken = new Script();
    broken.fail = true;
    List<ModelCallOptions> childOptions = new CopyOnWriteArrayList<>();
    ModelAdapter backup = new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> m) { return new AgentStep.AssistantStep("摘要", AgentStep.Kind.FINAL, null); }
      @Override public AgentStep next(List<ChatMessage> m, AgentLoopListener l, List<ToolDefinition> t, ModelCallOptions o) {
        childOptions.add(o);
        return next(m);
      }
    };
    ToolRegistry tools = DefaultTools.create();
    tools.addTools(List.of(new ExploreTool(new SubagentRunner(new FallbackModelAdapter(broken, backup), 6))));
    for (Script parent : List.of(new Script(explore("e1")), new Script(explore("e1"), explore("e2")),
        new Script(explore("e1"), read("r", "a.txt")))) {
      recorder.notices.clear();
      childOptions.clear();
      AgentLoop loop = loop(parent, tools);
      loop.setEffortSettings(ReasoningEffort.AUTO, null);
      TurnMetricsRecorder metrics = new TurnMetricsRecorder(null, "s1");
      loop.setTurnMetricsRecorder(metrics);
      List<ChatMessage> result = loop.runTurn(ask("请修复登录失败的问题"));
      int explores = (int) parent.batches.getFirst().stream().filter(c -> c.toolName().equals("explore")).count();
      assertEquals(explores, recorder.notices.size());
      assertEquals(FallbackModelAdapter.NOTICE, recorder.notices.getFirst());
      assertEquals(ReasoningEffort.LOW, childOptions.getFirst().effort());
      assertEquals(ReasoningEffort.DEFAULT, parent.options.getFirst().effort());
      assertTrue(output(result, "e1").contains("摘要"));
      assertEquals(2, metrics.latest().modelCalls());
      assertEquals(explores, metrics.latest().exploreModelCalls());
    }
    assertTrue(recorder.threads.stream().allMatch(t -> t == Thread.currentThread()));
    assertThrows(IllegalStateException.class, () -> new FallbackModelAdapter(broken, broken).next(List.of()));
  }

  @Test
  void t10MetricsRecordedForSuccessCancelAndError() throws Exception {
    TurnMetricsStore store = new TurnMetricsStore(sessions);
    TurnMetricsRecorder metrics = new TurnMetricsRecorder(store, "s1");
    ToolDefinition waiting = probe("probe", false, (id, in, ctx) -> {
      ctx.secretReadPrompt().confirm(null);
      return ToolResult.ok(id);
    });
    context = context.withSecretReadPrompt(request -> {
      try { Thread.sleep(150); } catch (InterruptedException ignored) { }
      return SecretReadDecision.deny();
    });
    Script ok = new Script(call("1", "probe"));
    ok.usage = new ProviderUsage(100, 20, 120, "test", 60, 0);
    AgentLoop loop = loop(ok, new ToolRegistry(List.of(waiting)));
    loop.setTurnMetricsRecorder(metrics);
    loop.runTurn(ask("处理一下"));
    TurnMetrics turn = metrics.latest();
    assertEquals(2, turn.modelCalls());
    assertEquals(200, turn.inputTokens());
    assertEquals(40, turn.outputTokens());
    assertEquals(120, turn.cacheReadTokens());
    assertTrue(turn.waitMillis() >= 140);
    assertTrue(turn.toolMillis() < turn.waitMillis());
    assertEquals(TurnMetrics.anchorOf("完成"), turn.anchor());
    assertTrue(new TurnMetricsRecorder(store, "s1").statusLine().startsWith("最近一轮："));

    Script broken = new Script();
    broken.fail = true;
    AgentLoop failing = loop(broken, DefaultTools.create());
    failing.setTurnMetricsRecorder(metrics);
    assertThrows(IllegalStateException.class, () -> failing.runTurn(ask("处理一下")));
    assertEquals(1, metrics.latest().modelCalls());
    assertEquals("", metrics.latest().anchor());

    AgentLoop[] holder = new AgentLoop[1];
    ToolDefinition cancelling = probe("probe", false, (id, in, ctx) -> { holder[0].cancel(); return ToolResult.ok(id); });
    holder[0] = loop(new Script(call("1", "probe"), call("2", "probe")), new ToolRegistry(List.of(cancelling)));
    holder[0].setTurnMetricsRecorder(metrics);
    holder[0].runTurn(ask("处理一下"));
    assertEquals(3, store.read("s1").size());
    assertFalse(metrics.latest().usageAvailable());
    assertTrue(metrics.latest().display().contains("用量未提供"));

    assertEquals(Set.of(2), TurnMetrics.match(List.of("完成", "别的", "完成"), List.of(turn)).keySet());
    store.delete("s1");
    assertTrue(store.read("s1").isEmpty());

    // 存储位置不可写时回答照常返回。
    Path blocked = Files.writeString(temp.resolve("blocked"), "x");
    AgentLoop unwritable = loop(new Script(), DefaultTools.create());
    unwritable.setTurnMetricsRecorder(new TurnMetricsRecorder(new TurnMetricsStore(blocked), "s1"));
    assertEquals("完成", ((ChatMessage.AssistantMessage) unwritable.runTurn(ask("处理一下")).getLast()).content());
  }

  @Test
  void t11GuidanceFollowsSurface() throws Exception {
    List<ChatMessage> input = List.of(new ChatMessage.SystemMessage("sys"), new ChatMessage.UserMessage("处理一下"));
    Script rich = new Script();
    AgentLoop loop = loop(rich, DefaultTools.create());
    loop.setResponseSurface(ResponseSurface.RICH);
    List<ChatMessage> result = loop.runTurn(input);
    assertTrue(((ChatMessage.SystemMessage) rich.requests.getFirst().getFirst()).content().contains("include a Mermaid"));
    assertEquals("sys", ((ChatMessage.SystemMessage) result.getFirst()).content());

    String text = SystemPromptAssembler.formatGuidance(ResponseSurface.TEXT);
    assertTrue(text.contains("numbered steps") && text.contains("path:line") && text.contains("written into files"));

    Script plain = new Script();
    loop(plain, DefaultTools.create()).runTurn(input);
    assertEquals("sys", ((ChatMessage.SystemMessage) plain.requests.getFirst().getFirst()).content());

    Script child = new Script();
    new SubagentRunner(child, 4).run("查找", "", context, null);
    assertTrue(((ChatMessage.SystemMessage) child.requests.getFirst().getFirst()).content().contains("不画图"));
  }
}
