package com.agentcode;

import com.agentcode.context.RepoMapService;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopPromptRefreshTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void laterModelCallSeesRewrittenAgentsMdInTheSameTurn() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    Path userHome = Files.createTempDirectory("agentcode-refresh-user");
    Path home = Files.createTempDirectory("agentcode-refresh-home");
    Path cwd = Files.createTempDirectory("agentcode-refresh-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", home.toString());
      Files.writeString(cwd.resolve("AGENTS.md"), "AGENTS_VERSION_ONE");

      List<String> seenPrompts = new ArrayList<>();
      AtomicInteger calls = new AtomicInteger();
      ModelAdapter model = messages -> {
        ChatMessage first = messages.getFirst();
        seenPrompts.add(first instanceof ChatMessage.SystemMessage system ? system.content() : "");
        if (calls.getAndIncrement() == 0) {
          Files.writeString(cwd.resolve("AGENTS.md"), "AGENTS_VERSION_TWO");
          return new AgentStep.ToolCallsStep(
              List.of(new ToolCall("toolu_list", "list_files", MAPPER.createObjectNode().put("path", "."))),
              "",
              AgentStep.ContentKind.PROGRESS,
              null);
        }
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      };

      AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
          new ToolContext(cwd, new PermissionManager(cwd)), 8);
      loop.setPromptAssembler(new SystemPromptAssembler(new RepoMapService()));
      List<ChatMessage> messages = new ArrayList<>();
      messages.add(new ChatMessage.SystemMessage("stale"));
      messages.add(new ChatMessage.UserMessage("continue"));
      loop.runTurn(messages);

      assertTrue(seenPrompts.getFirst().contains("AGENTS_VERSION_ONE"), seenPrompts.getFirst());
      assertTrue(seenPrompts.getLast().contains("AGENTS_VERSION_TWO"), seenPrompts.getLast());
    } finally {
      restore("agentcode.home", previousHome);
      restore("user.home", previousUserHome);
    }
  }

  private static void restore(String key, String value) {
    if (value == null) System.clearProperty(key);
    else System.setProperty(key, value);
  }
}
