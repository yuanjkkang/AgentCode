package com.agentcode.mode;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.manage.ManagementStore;
import com.agentcode.mcp.FakeMcpServer;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tools.DefaultTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopMcpModeTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void planModeHidesAndRejectsDynamicMcpTools() throws Exception {
    Path home = Files.createTempDirectory("agentcode-mcp-mode-home");
    Path cwd = Files.createTempDirectory("agentcode-mcp-mode-project");
    System.setProperty("agentcode.home", home.toString());
    Path script = FakeMcpServer.write(cwd);
    Files.writeString(cwd.resolve(".mcp.json"), """
        { "mcpServers": { "demo": { "command": "node", "args": ["%s"], "protocol": "content-length" } } }
        """.formatted(script.toAbsolutePath()));
    ModeController mode = new ModeController();
    mode.switchIdle(AgentMode.PLAN);
    SessionMcpCatalog catalog = new SessionMcpCatalog(new ManagementStore());
    List<String> visible = new ArrayList<>();
    AtomicInteger calls = new AtomicInteger();
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }

      @Override
      public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        visible.clear();
        visible.addAll(visibleTools.stream().map(ToolDefinition::name).toList());
        if (calls.getAndIncrement() == 0) {
          return new AgentStep.ToolCallsStep(
              List.of(new ToolCall("toolu_mcp", "mcp_demo_echo", MAPPER.createObjectNode())),
              "",
              AgentStep.ContentKind.PROGRESS,
              null);
        }
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
    };
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode), 4);
    loop.setSessionMcpCatalog(catalog);
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("inspect"));
    List<ChatMessage> result = loop.runTurn(messages);

    Set<String> names = visible.stream().collect(Collectors.toSet());
    assertTrue(names.contains("read_mcp_resource"));
    assertFalse(names.stream().anyMatch(name -> name.startsWith("mcp_")));
    assertTrue(result.stream().anyMatch(message -> message instanceof ChatMessage.ToolResultMessage tool
        && tool.content() != null
        && tool.content().contains("计划模式")
        && tool.content().contains("mcp_demo_echo")), result.toString());
  }

  @Test
  void productionLoopPassesSessionMcpToolsToThreeArgNext() throws Exception {
    Path home = Files.createTempDirectory("agentcode-mcp-visible-home");
    Path cwd = Files.createTempDirectory("agentcode-mcp-visible-project");
    System.setProperty("agentcode.home", home.toString());
    Path script = FakeMcpServer.write(cwd);
    Files.writeString(cwd.resolve(".mcp.json"), """
        { "mcpServers": { "demo": { "command": "node", "args": ["%s"], "protocol": "content-length" } } }
        """.formatted(script.toAbsolutePath()));
    SessionMcpCatalog catalog = new SessionMcpCatalog(new ManagementStore());
    List<String> visible = new ArrayList<>();
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }

      @Override
      public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        visible.clear();
        visible.addAll(visibleTools.stream().map(ToolDefinition::name).toList());
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
    };
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)), 4);
    loop.setSessionMcpCatalog(catalog);
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("inspect"));
    loop.runTurn(messages);

    assertTrue(visible.contains("mcp_demo_echo"), visible.toString());
    assertTrue(visible.contains("mcp_demo_peek"), visible.toString());
    assertTrue(visible.contains("read_file"), visible.toString());
  }

  @Test
  void answerTurnHidesMutatingMcpAndKeepsReadonlyHintTool() throws Exception {
    Path home = Files.createTempDirectory("agentcode-mcp-answer-home");
    Path cwd = Files.createTempDirectory("agentcode-mcp-answer-project");
    System.setProperty("agentcode.home", home.toString());
    Path script = FakeMcpServer.write(cwd);
    Files.writeString(cwd.resolve(".mcp.json"), """
        { "mcpServers": { "demo": { "command": "node", "args": ["%s"], "protocol": "content-length" } } }
        """.formatted(script.toAbsolutePath()));
    ModeController mode = new ModeController();
    SessionMcpCatalog catalog = new SessionMcpCatalog(new ManagementStore());
    List<String> visible = new ArrayList<>();
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }

      @Override
      public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        visible.clear();
        visible.addAll(visibleTools.stream().map(ToolDefinition::name).toList());
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
    };
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, new PermissionManager(cwd)).withModeController(mode), 4);
    loop.setSessionMcpCatalog(catalog);
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage.SystemMessage("base"));
    messages.add(new ChatMessage.UserMessage("还有没有要优化的地方"));
    loop.runTurn(messages);

    assertTrue(visible.contains("mcp_demo_peek"), visible.toString());
    assertFalse(visible.contains("mcp_demo_echo"), visible.toString());
    assertTrue(visible.contains("read_mcp_resource"), visible.toString());
    assertFalse(visible.contains("write_file"), visible.toString());
  }
}
