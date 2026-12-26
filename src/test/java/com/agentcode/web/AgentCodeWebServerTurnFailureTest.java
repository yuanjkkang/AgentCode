package com.agentcode.web;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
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

class AgentCodeWebServerTurnFailureTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-fail-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void failedTurnPublishesReasonAndNextStepAndSessionStaysIdle() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-fail-turn");
    ModelAdapter model = new ModelAdapter() {
      @Override
      public AgentStep next(List<ChatMessage> messages) {
        throw new IllegalStateException("模型请求失败：HTTP 401 unauthorized");
      }
    };
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS.withAuthToken("secret-token-value"),
        DefaultTools.create(), model, new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = post(port, "/api/sessions", "{}").path("active").asText();
      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"请继续\"}"));

      JsonNode transcript = waitUntilIdle(port, sessionId);
      JsonNode trace = get(port, "/api/sessions/" + sessionId + "/trace");
      String combined = transcript.toString() + trace.toString();
      assertTrue(combined.contains("401"), combined);
      assertTrue(combined.contains("密钥") || combined.contains("协议"), combined);
      assertFalse(combined.contains("secret-token-value"), combined);
      assertFalse(findSession(get(port, "/api/state"), sessionId).path("running").asBoolean());

      assertEquals(200, postStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"再发一条\"}"));
      waitUntilIdle(port, sessionId);
    }
  }

  @Test
  void mockStartupShowsMockInState() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-mock-display");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS.withModel("deepseek-flash"),
        DefaultTools.create(), new com.agentcode.model.MockModelAdapter(), new PermissionManager(cwd))) {
      server.applyMockFlag(true);
      int port = server.start(0);
      JsonNode state = get(port, "/api/state");
      assertEquals("mock", state.path("model").asText());
    }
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
