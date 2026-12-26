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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCodeWebServerProtocolTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-protocol-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void settingsExposeProtocolAndRejectUnknownValues() throws Exception {
    var cwd = Files.createTempDirectory("agentcode-web-protocol");
    RuntimeConfig config = RuntimeConfig.DEFAULTS
        .withModel("claude-test")
        .withBaseUrl("https://example.test")
        .withAuthToken("secret-token-value");
    try (var server = new AgentCodeWebServer(cwd, config, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);

      JsonNode initial = get(port, "/api/settings");
      assertEquals("anthropic", initial.path("protocol").asText());
      assertFalse(initial.path("openaiSupportsImages").asBoolean());
      assertFalse(initial.toString().contains("secret-token-value"), initial.toString());

      JsonNode saved = post(port, "/api/settings",
          "{\"protocol\":\"openai\",\"openaiSupportsImages\":true,\"model\":\"claude-test\"}");
      assertEquals("openai", saved.path("protocol").asText());
      assertTrue(saved.path("openaiSupportsImages").asBoolean());
      assertEquals("openai", get(port, "/api/state").path("protocol").asText());

      HttpResponse<String> rejected = postRaw(port, "/api/settings", "{\"protocol\":\"gemini\"}");
      assertEquals(400, rejected.statusCode(), rejected.body());
      assertTrue(rejected.body().contains("anthropic"), rejected.body());
      assertTrue(rejected.body().contains("openai"), rejected.body());
      assertTrue(rejected.body().contains("mock"), rejected.body());
      assertEquals("openai", get(port, "/api/settings").path("protocol").asText());
    }
  }

  private JsonNode get(int port, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build();
    var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private JsonNode post(int port, String path, String body) throws Exception {
    HttpResponse<String> response = postRaw(port, path, body);
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private HttpResponse<String> postRaw(int port, String path, String body) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }
}
