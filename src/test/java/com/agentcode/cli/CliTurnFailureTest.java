package com.agentcode.cli;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliTurnFailureTest {
  private String previousHome;

  @BeforeEach
  void isolateHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-cli-fail-home").toString());
  }

  @AfterEach
  void restoreHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void failedTurnPrintsNextStepAndKeepsTheSession() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-fail-turn");
    PermissionManager permissions = new PermissionManager(cwd);
    var tools = DefaultTools.create();
    ModelAdapter model = failingModel("模型请求失败：HTTP 401 unauthorized");
    var session = new CliSession(cwd, permissions,
        new AgentLoop(model, tools, new ToolContext(cwd, permissions), 4));
    session.config = RuntimeConfig.DEFAULTS.withAuthToken("secret-token-value");
    session.turns = new CliTurnExecutor(session.loop);

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    PrintStream original = System.out;
    try {
      System.setOut(new PrintStream(output));
      AgentCodeCli.runUserTurn(session, "请继续", new NoopCliInput());
    } finally {
      System.setOut(original);
    }

    String text = output.toString();
    assertTrue(text.contains("401"), text);
    assertTrue(text.contains("密钥"), text);
    assertEquals(1, text.split("请检查密钥、地址和协议后再发。", -1).length - 1, text);
    assertFalse(text.contains("secret-token-value"), text);
    assertTrue(session.messages.stream().anyMatch(ChatMessage.UserMessage.class::isInstance));
  }

  private static ModelAdapter failingModel(String message) {
    return new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        throw new IllegalStateException(message);
      }
    };
  }

  private static final class NoopCliInput implements CliInput {
    @Override
    public String readLine(String prompt) {
      return null;
    }

    @Override
    public void close() {
    }
  }
}
