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
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCodeWebServerPlanConfirmTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-plan-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void confirmingPlanSwitchesModeAndUnknownIdReturnsNotFound() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-plan-confirm");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        planModel(), new PermissionManager(cwd))) {
      int port = server.start(0);
      assertEquals(404, postStatus(port, "/api/plan-confirms/missing", "{\"choice\":\"EXECUTE_ASK\"}"));

      String sessionId = post(port, "/api/sessions", "{}").path("active").asText();
      post(port, "/api/sessions/" + sessionId + "/mode", "{\"mode\":\"PLAN\"}");
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"先给计划\"}"));

      JsonNode pending = waitFor(port, "pendingPlanConfirm");
      assertTrue(pending.path("planText").asText().contains("改 README"));
      assertTrue(pending.path("renderedHtml").asText().contains("<p>"));
      assertEquals(200, postStatus(port, "/api/plan-confirms/" + pending.path("id").asText(),
          "{\"choice\":\"EXECUTE_ASK\"}"));

      waitUntilIdle(port, sessionId);
      JsonNode session = findSession(get(port, "/api/state"), sessionId);
      assertEquals("ASK", session.path("mode").asText());
    }
  }

  @Test
  void cancelDuringPlanConfirmStaysInPlan() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-plan-cancel");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        planModel(), new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = post(port, "/api/sessions", "{}").path("active").asText();
      post(port, "/api/sessions/" + sessionId + "/mode", "{\"mode\":\"PLAN\"}");
      post(port, "/api/sessions/" + sessionId + "/messages", "{\"content\":\"先给计划\"}");

      waitFor(port, "pendingPlanConfirm");
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/cancel", "{}"));
      waitUntilIdle(port, sessionId);

      JsonNode session = findSession(get(port, "/api/state"), sessionId);
      assertEquals("PLAN", session.path("mode").asText());
    }
  }

  private static ModelAdapter planModel() {
    return messages -> {
      boolean confirmed = messages.stream().anyMatch(message ->
          message instanceof ChatMessage.ToolResultMessage result
              && "present_plan".equals(result.toolName())
              && result.content() != null
              && result.content().contains("确认并开始执行"));
      if (confirmed) {
        return new AgentStep.AssistantStep("开始执行", AgentStep.Kind.FINAL, null);
      }
      return new AgentStep.ToolCallsStep(
          List.of(new ToolCall("toolu_plan", "present_plan",
              MAPPER.createObjectNode().put("planText", "改 README，风险是文档过期"))),
          "这是计划",
          AgentStep.ContentKind.PROGRESS,
          null);
    };
  }

  private JsonNode waitFor(int port, String field) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      JsonNode items = get(port, "/api/state").path(field);
      if (items.isArray() && items.size() > 0) return items.get(0);
      if (items.isObject() && items.has("id")) return items;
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

  private static JsonNode findSession(JsonNode state, String id) {
    for (JsonNode session : state.path("sessions")) {
      if (id.equals(session.path("id").asText())) return session;
    }
    throw new AssertionError("session not found: " + id);
  }
}
