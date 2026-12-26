package com.agentcode.web;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tools.DefaultTools;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AgentCodeWebServerModeTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-mode-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void newSessionDefaultsToAskAndIdleSwitchIsIndependent() throws Exception {
    var cwd = Files.createTempDirectory("agentcode-web-mode");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      JsonNode first = post(port, "/api/sessions", "{}");
      String firstId = first.path("active").asText();
      JsonNode firstSession = findSession(first, firstId);
      assertEquals("ASK", firstSession.path("mode").asText());
      assertEquals("改前询问", firstSession.path("modeLabel").asText());
      String expectedSandbox = System.getProperty("os.name", "").toLowerCase().contains("mac") ? "已隔离" : "未隔离";
      assertEquals(expectedSandbox, firstSession.path("sandboxLabel").asText());

      JsonNode switched = post(port, "/api/sessions/" + firstId + "/mode", "{\"mode\":\"PLAN\"}");
      assertEquals("PLAN", findSession(switched, firstId).path("mode").asText());

      post(port, "/api/sessions/" + firstId + "/messages", "{\"content\":\"hello\"}");
      JsonNode second = post(port, "/api/sessions", "{}");
      String secondId = second.path("active").asText();
      assertNotEquals(firstId, secondId);
      assertEquals("ASK", findSession(second, secondId).path("mode").asText());
      assertEquals("PLAN", findSession(second, firstId).path("mode").asText());
    }
  }

  @Test
  void startupModeOverridesRestoredSession() throws Exception {
    var cwd = Files.createTempDirectory("agentcode-web-startup-mode");
    String sessionId;
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      JsonNode created = post(port, "/api/sessions", "{}");
      sessionId = created.path("active").asText();
      post(port, "/api/sessions/" + sessionId + "/messages", "{\"content\":\"hello\"}");
    }
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      server.applyStartupMode(com.agentcode.mode.AgentMode.READONLY);
      int port = server.start(0);
      JsonNode session = findSession(get(port, "/api/state"), sessionId);
      assertEquals("READONLY", session.path("mode").asText());
    }
  }

  private static JsonNode get(int port, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build();
    var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private static JsonNode post(int port, String path, String body) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private static JsonNode findSession(JsonNode state, String id) {
    for (JsonNode session : state.path("sessions")) {
      if (id.equals(session.path("id").asText())) return session;
    }
    throw new AssertionError("session not found: " + id);
  }
}
