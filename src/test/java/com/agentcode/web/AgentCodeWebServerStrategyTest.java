package com.agentcode.web;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.context.RepoMapService;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tools.DefaultTools;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCodeWebServerStrategyTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-strategy-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void twoFailedToolsExposeIdleNoticeAndTurnNotice() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-strategy");
    AtomicInteger calls = new AtomicInteger();
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        int call = calls.getAndIncrement();
        if (call < 2) {
          return new AgentStep.ToolCallsStep(
              List.of(new ToolCall("toolu_missing_" + call, "read_file",
                  MAPPER.createObjectNode().put("path", "missing-" + call + ".txt"))),
              "",
              AgentStep.ContentKind.PROGRESS,
              null);
        }
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
    };
    var workspace = new AgentCodeWebServer.Workspace(
        cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(), model, new PermissionManager(cwd),
        new GitCheckpointService(), new SystemPromptAssembler(new RepoMapService()), new RepoMapService());
    try (var server = new AgentCodeWebServer(workspace, requested -> workspace)) {
      int port = server.start(0);
      String sessionId = post(port, "/api/sessions", "{}").path("active").asText();
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"读缺失文件\"}"));
      waitUntilIdle(port, sessionId);

      JsonNode idle = findSession(get(port, "/api/state"), sessionId);
      assertTrue(idle.path("strategyIdleNotice").asText("").contains("连续工具失败"), idle.toString());

      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"继续\"}"));
      waitUntilIdle(port, sessionId);
      JsonNode after = findSession(get(port, "/api/state"), sessionId);
      assertTrue(after.path("strategyTurnNotice").asText("").contains("连续工具失败"), after.toString());
      JsonNode trace = get(port, "/api/sessions/" + sessionId + "/trace");
      assertTrue(trace.toString().contains("strategy_notice"), trace.toString());
    }
  }

  private JsonNode waitUntilIdle(int port, String sessionId) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
    JsonNode session = MAPPER.createObjectNode();
    while (System.nanoTime() < deadline) {
      session = findSession(get(port, "/api/state"), sessionId);
      if (!session.path("running").asBoolean()) return session;
      Thread.sleep(20);
    }
    throw new AssertionError("会话在超时前没有结束: " + session);
  }

  private JsonNode post(int port, String path, String body) throws Exception {
    var response = send(port, path, body);
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private JsonNode get(int port, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build();
    var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private int postStatus(int port, String path, String body) throws Exception {
    return send(port, path, body).statusCode();
  }

  private HttpResponse<String> send(int port, String path, String body) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static JsonNode findSession(JsonNode state, String id) {
    for (JsonNode session : state.path("sessions")) {
      if (id.equals(session.path("id").asText())) return session;
    }
    throw new AssertionError("session not found: " + id);
  }
}
