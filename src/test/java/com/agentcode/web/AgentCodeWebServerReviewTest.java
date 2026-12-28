package com.agentcode.web;

import com.agentcode.config.RuntimeConfig;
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
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCodeWebServerReviewTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-review-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void rejectingDiffLeavesTheFileUnchanged() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-review-reject");
    Files.writeString(cwd.resolve("note.txt"), "before");
    ModelAdapter model = writeModel("note.txt", "after");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        model, new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = post(port, "/api/sessions", "{}").path("active").asText();
      // 全部询问模式下改文件仍先问路径，再确认每一次 Diff。
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/mode",
          "{\"mode\":\"ASK_ALL\"}"));
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"please write a file\"}"));

      JsonNode approval = waitFor(port, "pendingApprovals");
      assertEquals("edit", approval.path("kind").asText());
      assertEquals(200, postStatus(port, "/api/permissions/" + approval.path("id").asText(),
          "{\"decision\":\"ALLOW_ONCE\",\"autoPolicy\":\"ASK\"}"));

      JsonNode review = waitFor(port, "pendingReviews");
      assertTrue(review.path("diff").asText().contains("after"), review.toString());
      assertEquals(200, postStatus(port, "/api/reviews/" + review.path("id").asText(),
          "{\"accepted\":false,\"feedback\":\"keep before\"}"));

      waitUntilIdle(port, sessionId);
      assertEquals("before", Files.readString(cwd.resolve("note.txt")));
    }
  }

  @Test
  void acceptingDiffWritesTheFile() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-review-accept");
    Files.writeString(cwd.resolve("note.txt"), "before");
    ModelAdapter model = writeModel("note.txt", "after");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        model, new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = post(port, "/api/sessions", "{}").path("active").asText();
      // 全部询问模式下改文件仍先问路径，再确认每一次 Diff。
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/mode",
          "{\"mode\":\"ASK_ALL\"}"));
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"please write a file\"}"));

      JsonNode approval = waitFor(port, "pendingApprovals");
      assertEquals(200, postStatus(port, "/api/permissions/" + approval.path("id").asText(),
          "{\"decision\":\"ALLOW_ONCE\",\"autoPolicy\":\"ASK\"}"));

      JsonNode review = waitFor(port, "pendingReviews");
      assertEquals(200, postStatus(port, "/api/reviews/" + review.path("id").asText(),
          "{\"accepted\":true,\"feedback\":\"\"}"));

      waitUntilIdle(port, sessionId);
      assertEquals("after", Files.readString(cwd.resolve("note.txt")));
    }
  }

  @Test
  void askModeWritesDirectlyWithoutPerWriteDiff() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-review-ask");
    Files.writeString(cwd.resolve("note.txt"), "before");
    ModelAdapter model = writeModel("note.txt", "after");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        model, new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = post(port, "/api/sessions", "{}").path("active").asText();
      // 改前询问下工作区内改文件直接写入，不再逐个问路径或确认 Diff。
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"please write a file\"}"));

      waitUntilIdle(port, sessionId);
      assertEquals("after", Files.readString(cwd.resolve("note.txt")));
    }
  }

  @Test
  void unknownReviewReturnsNotFound() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-review-missing");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new com.agentcode.model.MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      assertEquals(404, postStatus(port, "/api/reviews/missing", "{\"accepted\":true}"));
    }
  }

  private static ModelAdapter writeModel(String path, String content) {
    return messages -> {
      boolean hasToolResult = messages.stream().anyMatch(ChatMessage.ToolResultMessage.class::isInstance);
      if (hasToolResult) {
        return new AgentStep.AssistantStep("done", AgentStep.Kind.FINAL, null);
      }
      return new AgentStep.ToolCallsStep(
          List.of(new ToolCall("toolu_write", "write_file", MAPPER.createObjectNode()
              .put("path", path)
              .put("content", content))),
          "",
          AgentStep.ContentKind.PROGRESS,
          null);
    };
  }

  private JsonNode waitFor(int port, String field) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      JsonNode items = get(port, "/api/state").path(field);
      if (items.size() > 0) return items.get(0);
      Thread.sleep(20);
    }
    throw new AssertionError(field + " 在超时前没有出现");
  }

  private void waitUntilIdle(int port, String sessionId) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      for (JsonNode session : get(port, "/api/state").path("sessions")) {
        if (sessionId.equals(session.path("id").asText()) && !session.path("running").asBoolean()) return;
      }
      Thread.sleep(20);
    }
    throw new AssertionError("会话在超时前没有结束");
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
}
