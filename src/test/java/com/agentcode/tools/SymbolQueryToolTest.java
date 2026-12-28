package com.agentcode.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.mcp.McpServeExposure;
import com.agentcode.mode.AgentMode;
import com.agentcode.mode.ModeController;
import com.agentcode.mode.ToolAccessPolicy;
import com.agentcode.mode.TurnIntent;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tool.ToolResult;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SymbolQueryToolTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void t5FindDefinitionReturnsPathAndLine() throws Exception {
    Path cwd = sampleRepo();
    ToolResult result = tools().execute("find_definition",
        MAPPER.createObjectNode().put("symbol", "greet"), context(cwd));
    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("Greeter.java"), result.output());
    assertTrue(result.output().contains(":"), result.output());
  }

  @Test
  void t6DuplicateNamesReturnAllCandidates() throws Exception {
    Path cwd = sampleRepo();
    Path other = cwd.resolve("src/main/java/com/demo/Other.java");
    Files.writeString(other, """
        package com.demo;
        public class Other {
          public String greet(String name) { return name; }
        }
        """);
    ToolResult result = tools().execute("find_definition",
        MAPPER.createObjectNode().put("symbol", "greet"), context(cwd));
    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("Greeter.java"), result.output());
    assertTrue(result.output().contains("Other.java"), result.output());
  }

  @Test
  void t7MissingSymbolExplainsNextStep() throws Exception {
    Path cwd = sampleRepo();
    ToolResult result = tools().execute("find_definition",
        MAPPER.createObjectNode().put("symbol", "missingSymbol"), context(cwd));
    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("没有找到定义"), result.output());
    assertTrue(result.output().contains("下一步"), result.output());
  }

  @Test
  void t8FindReferencesReturnsCallSites() throws Exception {
    Path cwd = sampleRepo();
    Files.writeString(cwd.resolve("src/main/java/com/demo/OtherCaller.java"), """
        package com.demo;
        public class OtherCaller {
          public String call(Greeter greeter) { return greeter.greet("b"); }
        }
        """);
    ToolResult result = tools().execute("find_references",
        MAPPER.createObjectNode().put("symbol", "greet"), context(cwd));
    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("Caller.java"), result.output());
    assertTrue(result.output().contains("OtherCaller.java"), result.output());
  }

  @Test
  void t9FindImplementationsReturnsBothTypes() throws Exception {
    Path cwd = sampleRepo();
    Files.writeString(cwd.resolve("src/main/java/com/demo/Hello.java"), """
        package com.demo;
        public interface Hello { String greet(String name); }
        """);
    Files.writeString(cwd.resolve("src/main/java/com/demo/Greeter.java"), """
        package com.demo;
        public class Greeter implements Hello {
          public String greet(String name) { return name; }
        }
        """);
    Files.writeString(cwd.resolve("src/main/java/com/demo/Other.java"), """
        package com.demo;
        public class Other implements Hello {
          public String greet(String name) { return name; }
        }
        """);
    ToolResult result = tools().execute("find_implementations",
        MAPPER.createObjectNode().put("symbol", "Hello"), context(cwd));
    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("Greeter"), result.output());
    assertTrue(result.output().contains("Other"), result.output());
  }

  @Test
  void t10NonJavaReferencesAreUnsupported() throws Exception {
    Path cwd = Files.createTempDirectory("p9-py");
    Files.writeString(cwd.resolve("app.py"), "def greet(name):\n    return name\n");
    ToolResult result = tools().execute("find_references",
        MAPPER.createObjectNode().put("symbol", "greet"), context(cwd));
    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("尚未提供"), result.output());
  }

  @Test
  void t11PlanReadonlyAndAnswerCanQueryButNotWrite() throws Exception {
    Path cwd = sampleRepo();
    assertTrue(ToolAccessPolicy.allows(AgentMode.PLAN, TurnIntent.WORK, "find_definition", false));
    assertTrue(ToolAccessPolicy.allows(AgentMode.READONLY, TurnIntent.WORK, "find_references", false));
    assertTrue(ToolAccessPolicy.allows(AgentMode.ASK, TurnIntent.ANSWER, "find_implementations", false));
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.READONLY);
    ToolContext context = context(cwd).withModeController(mode);
    ToolResult query = tools().execute("find_definition",
        MAPPER.createObjectNode().put("symbol", "greet"), context);
    ToolResult write = tools().execute("write_file",
        MAPPER.createObjectNode().put("path", "x.txt").put("content", "no"), context);
    assertTrue(query.ok(), query.output());
    assertFalse(write.ok());
  }

  @Test
  void t12EmptyQueryDoesNotCountAsEmptyGrep() throws Exception {
    Path cwd = sampleRepo();
    java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
    java.util.List<String> outputs = new java.util.ArrayList<>();
    com.agentcode.model.ModelAdapter model = new com.agentcode.model.ModelAdapter() {
      @Override public com.agentcode.core.AgentStep next(java.util.List<com.agentcode.core.ChatMessage> messages) {
        return new com.agentcode.core.AgentStep.AssistantStep("done",
            com.agentcode.core.AgentStep.Kind.FINAL, null);
      }
      @Override public com.agentcode.core.AgentStep next(
          java.util.List<com.agentcode.core.ChatMessage> messages,
          com.agentcode.core.AgentLoopListener listener,
          java.util.List<com.agentcode.tool.ToolDefinition> visibleTools) {
        int index = calls.getAndIncrement();
        if (index < 3) {
          return new com.agentcode.core.AgentStep.ToolCallsStep(
              java.util.List.of(new com.agentcode.core.ToolCall("q" + index, "find_definition",
                  MAPPER.createObjectNode().put("symbol", "missing" + index))),
              "", com.agentcode.core.AgentStep.ContentKind.PROGRESS, null);
        }
        if (index == 3) {
          return new com.agentcode.core.AgentStep.ToolCallsStep(
              java.util.List.of(new com.agentcode.core.ToolCall("g1", "grep_files",
                  MAPPER.createObjectNode().put("pattern", "no-such"))),
              "", com.agentcode.core.AgentStep.ContentKind.PROGRESS, null);
        }
        return next(messages);
      }
    };
    com.agentcode.core.AgentLoop loop = new com.agentcode.core.AgentLoop(
        model, tools(), context(cwd), 8,
        new com.agentcode.core.AgentLoopListener() {
          @Override public void onToolResult(String toolName, String output, boolean isError) {
            outputs.add(output == null ? "" : output);
          }
        }, 200_000);
    loop.runTurn(java.util.List.of(new com.agentcode.core.ChatMessage.UserMessage("查符号")));
    assertTrue(outputs.stream().anyMatch(text -> text.contains("没有找到定义")), outputs.toString());
    assertFalse(outputs.stream().anyMatch(text -> text.contains("连续 3 次文本搜索没有匹配")),
        outputs.toString());
  }

  @Test
  void t13ProductionFactoryHasQueryToolsOldFactoryDoesNot() {
    ToolRegistry old = DefaultTools.create();
    ToolRegistry production = DefaultTools.create(
        WorkspaceServices.createDefault(), null, new ExploreTool(null));
    ToolRegistry mcp = DefaultTools.createMcp(WorkspaceServices.createDefault());
    assertNull(old.find("find_definition"));
    assertNotNull(production.find("find_definition"));
    assertNotNull(production.find("find_references"));
    assertNotNull(production.find("find_implementations"));
    assertNotNull(mcp.find("find_definition"));
    assertNull(mcp.find("explore"));
    assertNull(mcp.find("present_delivery_doc"));
  }

  @Test
  void t14McpListsQueryToolsAsReadonly() {
    assertTrue(McpServeExposure.listedTools().contains("find_definition"));
    assertTrue(McpServeExposure.listedTools().contains("find_references"));
    assertTrue(McpServeExposure.listedTools().contains("find_implementations"));
    assertFalse(McpServeExposure.listedTools().contains("explore"));
  }

  @Test
  void t27ExploreSubloopCanCallFindDefinition() throws Exception {
    Path cwd = sampleRepo();
    WorkspaceServices services = WorkspaceServices.createDefault(cwd);
    ToolRegistry bootstrap = DefaultTools.createMcp(services);
    java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
    com.agentcode.model.ModelAdapter exploreModel = new com.agentcode.model.ModelAdapter() {
      @Override public com.agentcode.core.AgentStep next(java.util.List<com.agentcode.core.ChatMessage> messages) {
        return next(messages, com.agentcode.core.AgentLoopListener.NOOP, java.util.List.of());
      }
      @Override public com.agentcode.core.AgentStep next(
          java.util.List<com.agentcode.core.ChatMessage> messages,
          com.agentcode.core.AgentLoopListener listener,
          java.util.List<com.agentcode.tool.ToolDefinition> visibleTools) {
        if (calls.incrementAndGet() == 1) {
          boolean visible = visibleTools.stream().anyMatch(tool -> "find_definition".equals(tool.name()));
          if (!visible) {
            return new com.agentcode.core.AgentStep.AssistantStep("子循环看不到查询工具",
                com.agentcode.core.AgentStep.Kind.FINAL, null);
          }
          return new com.agentcode.core.AgentStep.ToolCallsStep(
              java.util.List.of(new com.agentcode.core.ToolCall("d1", "find_definition",
                  MAPPER.createObjectNode().put("symbol", "greet"))),
              "", com.agentcode.core.AgentStep.ContentKind.PROGRESS, null);
        }
        String last = messages.stream()
            .filter(com.agentcode.core.ChatMessage.ToolResultMessage.class::isInstance)
            .map(com.agentcode.core.ChatMessage.ToolResultMessage.class::cast)
            .map(com.agentcode.core.ChatMessage.ToolResultMessage::content)
            .reduce((first, second) -> second)
            .orElse("");
        return new com.agentcode.core.AgentStep.AssistantStep("定义在 " + last,
            com.agentcode.core.AgentStep.Kind.FINAL, null);
      }
    };
    var runner = new com.agentcode.subagent.SubagentRunner(
        exploreModel, 8, com.agentcode.subagent.SubagentRunner.subagentTools(bootstrap));
    String output = runner.run("查 greet 的定义", "", context(cwd), null);
    assertTrue(output.contains("Greeter.java"), output);
  }

  private static ToolRegistry tools() {
    return DefaultTools.create(WorkspaceServices.createDefault(), null, new ExploreTool(null));
  }

  private static ToolContext context(Path cwd) {
    return new ToolContext(cwd, new PermissionManager(cwd));
  }

  private static Path sampleRepo() throws Exception {
    Path cwd = Files.createTempDirectory("p9-query");
    Path source = cwd.resolve("src/main/java/com/demo/Greeter.java");
    Files.createDirectories(source.getParent());
    Files.writeString(source, """
        package com.demo;
        public class Greeter {
          public String greet(String name) { return "hello " + name; }
        }
        """);
    Files.writeString(cwd.resolve("src/main/java/com/demo/Caller.java"), """
        package com.demo;
        public class Caller {
          public String call(Greeter greeter) { return greeter.greet("a"); }
        }
        """);
    return cwd;
  }
}
