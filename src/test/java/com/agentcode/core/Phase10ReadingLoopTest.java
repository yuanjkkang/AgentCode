package com.agentcode.core;

import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.EvidenceLedger;
import com.agentcode.subagent.SubagentRunner;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tool.ToolResult;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.ExploreTool;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Phase10ReadingLoopTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String STORE = "src/main/java/Store.java";
  private static final String CALLER = "src/main/java/Caller.java";
  private static final String DEFLECT = "好。需要继续看某一条调用链，直接说。";

  @TempDir Path temp;
  private Path cwd;
  private Path sessions;
  private ToolContext context;
  private EvidenceLedger ledger;
  private final List<String> outputs = new ArrayList<>();
  private final List<String> progress = new ArrayList<>();
  private final List<String> finals = new ArrayList<>();
  private int callIds;

  @BeforeEach
  void setUp() throws Exception {
    cwd = Files.createDirectories(temp.resolve("ws"));
    sessions = Files.createDirectories(temp.resolve("sessions"));
    Files.createDirectories(cwd.resolve("src/main/java"));
    Files.writeString(cwd.resolve(STORE), "class Store {\n  void save() {}\n}\n");
    Files.writeString(cwd.resolve(CALLER), "class Caller {\n  Store sessions;\n  void run() { sessions.save(); }\n}\n");
    context = new ToolContext(cwd, new PermissionManager(cwd));
    ledger = EvidenceLedger.load(sessions, "s1", cwd);
  }

  @Test
  void absoluteReadThenRelativeCitationIsAccepted() throws Exception {
    String answer = "结论：Store 负责保存。\n依据：" + STORE;
    run("评估一下", DefaultTools.create(), read(cwd.resolve(STORE).toString()), say(answer));
    assertEquals(List.of(answer), finals);
  }

  @Test
  void readAliasIsRecorded() throws Exception {
    run("评估一下", DefaultTools.create(),
        call("read_file", MAPPER.createObjectNode().put("file_path", STORE)), say("done"));
    assertTrue(ledger.hasBehaviorEvidence(cwd, STORE));
  }

  @Test
  void t8SubdirectorySearchReturnsOpenablePath() {
    ToolRegistry tools = DefaultTools.create();
    for (String scope : List.of("src/main", cwd.resolve("src/main").toString())) {
      ToolResult result = tools.execute("grep_files", grepInput("sessions.save").put("path", scope), context);
      assertTrue(result.output().startsWith(CALLER + ":3: "), result.output());
      assertTrue(tools.execute("read_file", MAPPER.createObjectNode().put("path", CALLER), context).ok());
    }
    ToolResult single = tools.execute("grep_files", grepInput("sessions.save").put("path", CALLER), context);
    assertTrue(single.output().startsWith(CALLER + ":3: "), single.output());
  }

  @Test
  void t9TruncationAndSkipNotesAreNotEvidence() throws Exception {
    Files.writeString(cwd.resolve(".env"), "TOKEN=placeholder\n");
    run("评估一下", DefaultTools.create(),
        call("grep_files", grepInput("class").put("maxResults", 1)), say("done"));
    assertTrue(outputs.getFirst().contains("[truncated"), outputs.toString());
    var records = MAPPER.readTree(sessions.resolve("s1.evidence.json").toFile()).path("records");
    assertEquals(1, records.size(), records.toString());
    assertTrue(records.get(0).path("path").asText().startsWith("src/main/"));
  }

  @Test
  void t21ExploreReturnsWorkspaceRelativePathsAndRecordsEvidence() throws Exception {
    ModelAdapter child = script(
        call("grep_files", grepInput("sessions.save").put("path", "src/main").put("maxResults", 1)),
        call("grep_files", grepInput("absent:12: text")),
        read(cwd.resolve(STORE).toString()),
        say("探索摘要"));
    ToolRegistry tools = DefaultTools.create();
    tools.addTools(List.of(new ExploreTool(new SubagentRunner(child, 8))));
    run("评估一下", tools, call("explore", MAPPER.createObjectNode().put("goal", "找保存逻辑")), say("done"));
    String output = outputs.getFirst();
    assertTrue(output.contains("引用路径：\n- " + CALLER + "\n- " + STORE + "\n已读路径：\n- " + STORE), output);
    assertTrue(ledger.hasBehaviorEvidence(cwd, STORE));
    assertTrue(ledger.hasOnlySearchEvidence(cwd, CALLER));
  }

  @Test
  void t10UndeclaredEscapedDotRetriesAsRegex() {
    String output = grep(grepInput("sessions\\."));
    assertTrue(output.startsWith("普通文本没有匹配，已按正则再搜。\n" + CALLER + ":3: "), output);
  }

  @Test
  void t11UndeclaredAlternationRetriesAsRegex() {
    String output = grep(grepInput("absent|sessions"));
    assertTrue(output.contains("已按正则再搜") && output.contains(CALLER), output);
    String empty = grep(grepInput("absent|missing"));
    assertTrue(empty.startsWith("没有匹配") && empty.contains("match=regex") && empty.contains("下一步"), empty);
    String invalid = grep(grepInput("absent("));
    assertTrue(invalid.startsWith("没有匹配") && invalid.contains("regex 设为 true"), invalid);
  }

  @Test
  void t12ExplicitTextSearchIsNotRewritten() {
    String output = grep(grepInput("sessions\\.").put("regex", false));
    assertTrue(output.startsWith("没有匹配") && output.contains("match=text"), output);
    assertTrue(output.contains("regex 设为 true"), output);
  }

  @Test
  void t13RepeatedSearchReusesCorrectedResult() throws Exception {
    int[] scans = {0};
    run("评估一下", countingGrep(scans),
        call("grep_files", grepInput("sessions\\.")),
        call("grep_files", grepInput("sessions\\.").put("path", ".")),
        call("grep_files", grepInput("sessions\\.").put("maxResults", 5)),
        say("done"));
    assertEquals(2, scans[0]);
    assertEquals("本轮已经搜过。\n" + outputs.get(0), outputs.get(1));
    assertTrue(outputs.get(1).contains(CALLER));
    assertTrue(progress.contains("普通文本没有匹配，已按正则再搜。"), progress.toString());
    assertTrue(progress.contains("本轮已经搜过。"), progress.toString());
  }

  @Test
  void t13RepeatedSearchAfterLimitStillReturnsCachedResult() throws Exception {
    run("评估一下", DefaultTools.create(),
        call("grep_files", grepInput("a1")), call("grep_files", grepInput("a2")),
        call("grep_files", grepInput("a3")), call("grep_files", grepInput("a3")),
        call("grep_files", grepInput("a4")), say("done"));
    assertTrue(outputs.get(3).startsWith("本轮已经搜过。\n没有匹配"), outputs.toString());
    assertTrue(outputs.get(4).contains("连续 3 次"), outputs.toString());
  }

  @Test
  void t14CorrectionCountsOnceAndRepeatKeepsCounter() throws Exception {
    run("评估一下", DefaultTools.create(),
        call("grep_files", grepInput("a1|b1")), call("grep_files", grepInput("a1|b1")),
        call("grep_files", grepInput("a2|b2")), call("grep_files", grepInput("a3|b3")),
        call("grep_files", grepInput("a4")), say("done"));
    assertTrue(outputs.get(3).startsWith("没有匹配"), outputs.toString());
    assertTrue(outputs.get(4).contains("连续 3 次"), outputs.toString());
  }

  @Test
  void t15TypeReferencesExplainFieldCalls() throws Exception {
    ToolRegistry tools = DefaultTools.create();
    tools.addTools(List.of(new com.agentcode.tools.SymbolQueryTool(
        com.agentcode.tools.SymbolQueryTool.Kind.REFERENCES, null)));
    run("评估一下", tools, call("find_references", MAPPER.createObjectNode().put("symbol", "Store")), say("done"));
    assertTrue(outputs.getFirst().contains("这是类型名引用"), outputs.toString());
    assertTrue(ledger.hasOnlySearchEvidence(cwd, CALLER));
    String method = tools.execute("find_references", MAPPER.createObjectNode().put("symbol", "save"), context).output();
    assertTrue(method.contains(CALLER) && !method.contains("这是类型名引用"), method);
    String none = tools.execute("find_references", MAPPER.createObjectNode().put("symbol", "Nothing"), context).output();
    assertFalse(none.contains("这是类型名引用"), none);
  }

  @Test
  void t27WriteInSameTurnDropsCachedSearch() throws Exception {
    int[] scans = {0};
    ToolRegistry tools = countingGrep(scans);
    tools.addTools(List.of(stub("write_file", () -> ToolResult.ok("written"))));
    run("please search", tools, call("grep_files", grepInput("class")),
        call("write_file", MAPPER.createObjectNode().put("path", STORE)),
        call("grep_files", grepInput("class")), say("done"));
    assertEquals(2, scans[0]);
  }

  @Test
  void t16DeflectedAnswerIsRetriedOnce() throws Exception {
    String good = "Caller 在 run 方法里调用 Store.save，保存发生在每次运行时。\n依据：" + CALLER;
    List<List<ChatMessage>> requests = new ArrayList<>();
    ModelAdapter scripted = script(read(CALLER), say(DEFLECT), say(good));
    List<ChatMessage> messages = loop(m -> { requests.add(List.copyOf(m)); return scripted.next(m); },
        DefaultTools.create()).runTurn(List.of(new ChatMessage.UserMessage("看调用方")));
    assertEquals(3, requests.size());
    assertTrue(progress.contains("正在补答"), progress.toString());
    assertTrue(requests.get(2).getLast().toString().contains(CALLER));
    assertEquals(List.of(good), finals);
    assertEquals(1, messages.stream().filter(ChatMessage.UserMessage.class::isInstance).count());
  }

  @Test
  void t17StillNoConclusionListsPaths() throws Exception {
    run("Store 这个类的作用", DefaultTools.create(), read(STORE),
        call("grep_files", grepInput("sessions.save")), say(DEFLECT), say(DEFLECT));
    String text = finals.getFirst();
    assertTrue(text.contains("本轮没有形成结论\n已读路径：\n- " + STORE + "\n已检索路径：\n- " + CALLER
        + "\n下一步：指定路径继续读，或把问题再说一次。"), text);
    assertFalse(text.contains("未知路径"), text);
    assertEquals(1, progress.stream().filter("正在补答"::equals).count());
  }

  @Test
  void retryFailureOrToolCallFallsBackToGapNotice() throws Exception {
    int[] writes = {0};
    ToolRegistry tools = new ToolRegistry(List.of(new com.agentcode.tools.ReadFileTool(),
        stub("write_file", () -> { writes[0]++; return ToolResult.ok("written"); })));
    run("看调用方", tools, read(STORE), say(DEFLECT), call("write_file", MAPPER.createObjectNode()));
    assertEquals(0, writes[0]);
    assertTrue(finals.getFirst().contains("本轮没有形成结论"));
    assertTrue(finals.getFirst().contains("已检索路径：\n- 无"));

    int[] n = {0};
    ModelAdapter failing = m -> switch (n[0]++) {
      case 0 -> read(STORE);
      case 1 -> say(DEFLECT);
      default -> throw new IllegalStateException("boom");
    };
    loop(failing, tools).runTurn(List.of(new ChatMessage.UserMessage("看调用方")));
    assertTrue(finals.get(1).startsWith(DEFLECT) && finals.get(1).contains("本轮没有形成结论"));
  }

  @Test
  void retryIgnoresRemainingSteps() throws Exception {
    AgentLoop loop = new AgentLoop(script(read(STORE), say(DEFLECT), say(DEFLECT)),
        DefaultTools.create(), context, 2, new AgentLoopListener() {
          @Override public void onAssistantMessage(String content) { finals.add(content); }
        }, 200_000);
    loop.setEvidenceLedger(ledger);
    loop.runTurn(List.of(new ChatMessage.UserMessage("看调用方")));
    assertTrue(finals.getFirst().contains("本轮没有形成结论"));
  }

  @Test
  void howItIsImplementedQuestionsAreChecked() {
    assertTrue(AnswerGapChecker.shouldCheck("SessionStore 是怎么实现的"));
    assertTrue(AnswerGapChecker.shouldCheck("这个功能如何实现"));
    assertFalse(AnswerGapChecker.shouldCheck("看看怎么实现的，然后修复它"));
    assertFalse(AnswerGapChecker.shouldCheck("实现这个调用"));
  }

  @Test
  void t18GreetingAndEmptySearchDoNotRetry() throws Exception {
    run("你好", DefaultTools.create(), read(STORE), say("你好"));
    run("看调用方", DefaultTools.create(), call("grep_files", grepInput("absent")), say(DEFLECT));
    assertFalse(progress.contains("正在补答"));
  }

  @Test
  void t19DailyWorkDoesNotRetry() throws Exception {
    run("帮我改这个文件里的调用", DefaultTools.create(), read(STORE), say("已完成"));
    ToolRegistry tools = new ToolRegistry(List.of(new com.agentcode.tools.ReadFileTool(),
        stub("write_file", () -> ToolResult.ok("written"))));
    run("调整调用顺序", tools, read(STORE), call("write_file", MAPPER.createObjectNode()), say("已完成"));
    assertFalse(progress.contains("正在补答"));
  }

  @Test
  void fullAnswerWithClosingOfferDoesNotRetry() throws Exception {
    String answer = "Store 负责保存会话记录，Caller 在每次运行 run 方法时调用它的 save 方法，把当前状态写回磁盘。"
        + "需要继续看细节的话直接说。";
    run("看调用方", DefaultTools.create(), read(STORE), say(answer));
    assertEquals(List.of(answer), finals);
  }

  @Test
  void t20CancelDuringRetryKeepsEvidence() throws Exception {
    AgentLoop[] holder = new AgentLoop[1];
    int[] n = {0};
    holder[0] = loop(m -> switch (n[0]++) {
      case 0 -> read(STORE);
      case 1 -> say(DEFLECT);
      default -> { holder[0].cancel(); yield say(DEFLECT); }
    }, DefaultTools.create());
    List<ChatMessage> messages = holder[0].runTurn(List.of(new ChatMessage.UserMessage("看调用方")));
    assertEquals("(Interrupted)", ((ChatMessage.AssistantMessage) messages.getLast()).content());
    assertTrue(finals.isEmpty());
    assertTrue(ledger.hasBehaviorEvidence(cwd, STORE));
  }

  @Test
  void t24LoopWithoutLedgerDoesNotRetry() throws Exception {
    ledger = null;
    context = context.withEvidenceLedger(null);
    run("看调用方", DefaultTools.create(), read(STORE), say(DEFLECT));
    assertEquals(List.of(DEFLECT), finals);
  }

  private String grep(ObjectNode input) {
    return DefaultTools.create().execute("grep_files", input, context).output();
  }

  private static ToolRegistry countingGrep(int[] scans) {
    var real = new com.agentcode.tools.GrepFilesTool();
    return new ToolRegistry(List.of(new com.agentcode.tool.ToolDefinition() {
      @Override public String name() { return "grep_files"; }
      @Override public String description() { return ""; }
      @Override public com.fasterxml.jackson.databind.JsonNode inputSchema() { return real.inputSchema(); }
      @Override public ToolResult run(com.fasterxml.jackson.databind.JsonNode input, ToolContext ctx) throws Exception {
        scans[0]++;
        return real.run(input, ctx);
      }
    }));
  }

  private static com.agentcode.tool.ToolDefinition stub(String name, java.util.function.Supplier<ToolResult> body) {
    return new com.agentcode.tool.ToolDefinition() {
      @Override public String name() { return name; }
      @Override public String description() { return ""; }
      @Override public com.fasterxml.jackson.databind.JsonNode inputSchema() { return MAPPER.createObjectNode(); }
      @Override public ToolResult run(com.fasterxml.jackson.databind.JsonNode input, ToolContext ctx) { return body.get(); }
    };
  }

  private List<ChatMessage> run(String task, ToolRegistry tools, AgentStep... steps) throws Exception {
    return loop(script(steps), tools).runTurn(List.of(new ChatMessage.UserMessage(task)));
  }

  private AgentLoop loop(ModelAdapter model, ToolRegistry tools) {
    AgentLoop loop = new AgentLoop(model, tools, context, 12, new AgentLoopListener() {
      @Override public void onToolResult(String toolName, String output, boolean isError) { outputs.add(output); }
      @Override public void onProgressMessage(String content) { progress.add(content); }
      @Override public void onAssistantMessage(String content) { finals.add(content); }
    }, 200_000);
    loop.setEvidenceLedger(ledger);
    return loop;
  }

  private static ModelAdapter script(AgentStep... steps) {
    int[] index = {0};
    return messages -> steps[Math.min(index[0]++, steps.length - 1)];
  }

  private static ObjectNode grepInput(String pattern) {
    return MAPPER.createObjectNode().put("pattern", pattern);
  }

  private AgentStep read(String path) {
    return call("read_file", MAPPER.createObjectNode().put("path", path));
  }

  private AgentStep call(String tool, ObjectNode input) {
    return new AgentStep.ToolCallsStep(List.of(new ToolCall("c" + callIds++, tool, input)),
        "", AgentStep.ContentKind.PROGRESS, null);
  }

  private static AgentStep say(String text) {
    return new AgentStep.AssistantStep(text, AgentStep.Kind.FINAL, null);
  }
}
