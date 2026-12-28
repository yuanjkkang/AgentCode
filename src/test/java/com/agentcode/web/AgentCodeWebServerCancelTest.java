package com.agentcode.web;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.core.ToolCall;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCodeWebServerCancelTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-cancel-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void cancelReturnsConflictWhenTheSessionIsIdle() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-cancel-idle");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new com.agentcode.model.MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();

      assertEquals(409, postStatus(port, "/api/sessions/" + sessionId + "/cancel", "{}"));
    }
  }

  @Test
  void cancelStopsTheRunningTurnAndPersistsInterrupted() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-cancel-running");
    CountDownLatch modelEntered = new CountDownLatch(1);
    CountDownLatch allowModelReturn = new CountDownLatch(1);
    ModelAdapter model = blockingFinalModel(modelEntered, allowModelReturn, "still working");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        model, new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"please keep working\"}"));
      assertTrue(modelEntered.await(2, TimeUnit.SECONDS), "模型调用应已开始");

      JsonNode cancelled = post(port, "/api/sessions/" + sessionId + "/cancel", "{}");
      assertTrue(cancelled.path("ok").asBoolean());
      allowModelReturn.countDown();

      JsonNode transcript = waitUntilIdle(port, sessionId);
      assertTrue(transcript.toString().contains("(Interrupted)"), transcript.toString());
      JsonNode session = findSession(get(port, "/api/state"), sessionId);
      assertFalse(session.path("running").asBoolean());
    }
  }

  @Test
  void cancelWhileWaitingForPermissionDeniesTheRequest() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-cancel-permission");
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        boolean hasToolResult = messages.stream().anyMatch(ChatMessage.ToolResultMessage.class::isInstance);
        if (hasToolResult) {
          return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
        }
        return new AgentStep.ToolCallsStep(
            List.of(new ToolCall("toolu_write", "write_file", MAPPER.createObjectNode()
                .put("path", "cancel-write.txt")
                .put("content", "should not land"))),
            "",
            AgentStep.ContentKind.PROGRESS,
            null);
      }
    };
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        model, new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();
      // 全部询问模式下改文件仍先问路径，才能测试取消审批。
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/mode",
          "{\"mode\":\"ASK_ALL\"}"));
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"please write a file\"}"));
      waitUntilPendingApproval(port);

      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/cancel", "{}"));
      JsonNode transcript = waitUntilIdle(port, sessionId);
      assertTrue(transcript.toString().contains("(Interrupted)"), transcript.toString());
      assertFalse(Files.exists(cwd.resolve("cancel-write.txt")));
      assertEquals(0, get(port, "/api/state").path("pendingApprovals").size());
    }
  }

  private static ModelAdapter blockingFinalModel(
      CountDownLatch modelEntered,
      CountDownLatch allowModelReturn,
      String answer
  ) {
    return new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        throw new AssertionError("streaming path should be used");
      }

      @Override
      public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener) {
        modelEntered.countDown();
        try {
          if (!allowModelReturn.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("timed out waiting to release the model");
          }
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(interrupted);
        }
        return new AgentStep.AssistantStep(answer, AgentStep.Kind.FINAL, null);
      }
    };
  }

  private JsonNode waitUntilIdle(int port, String sessionId) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    JsonNode transcript = MAPPER.createArrayNode();
    while (System.nanoTime() < deadline) {
      JsonNode session = findSession(get(port, "/api/state"), sessionId);
      transcript = get(port, "/api/sessions/" + sessionId + "/transcript");
      if (!session.path("running").asBoolean()) return transcript;
      Thread.sleep(20);
    }
    throw new AssertionError("会话在超时前没有结束: " + transcript);
  }

  private void waitUntilPendingApproval(int port) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      if (get(port, "/api/state").path("pendingApprovals").size() > 0) return;
      Thread.sleep(20);
    }
    throw new AssertionError("权限审批在超时前没有出现");
  }

  private JsonNode postSession(int port) throws Exception {
    return post(port, "/api/sessions", "{}");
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
