package com.agentcode.web;

import com.agentcode.config.RuntimeConfig;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCodeWebServerPathRuleTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-path-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void previewRejectsEnvAndUnknownSecretReadReturnsNotFound() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-path-rule");
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=fake-not-a-real-secret\n");
    Files.writeString(cwd.resolve("visible.txt"), "ok\n");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        messages -> new com.agentcode.core.AgentStep.AssistantStep("done",
            com.agentcode.core.AgentStep.Kind.FINAL, null),
        new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = post(port, "/api/sessions", "{}").path("active").asText();

      HttpResponse<String> denied = getRaw(port,
          "/api/files/content?sessionId=" + sessionId + "&path=.env");
      assertEquals(400, denied.statusCode(), denied.body());
      assertFalse(denied.body().contains("fake-not-a-real-secret"), denied.body());
      assertFalse(denied.body().contains("SECRET_TOKEN"), denied.body());

      JsonNode visible = get(port, "/api/files/content?sessionId=" + sessionId + "&path=visible.txt");
      assertEquals("ok\n", visible.path("content").asText());
      assertEquals(404, postStatus(port, "/api/secret-reads/missing", "{\"allowed\":true}"));
      assertEquals(404, postStatus(port, "/api/command-approvals/missing",
          "{\"commandAllowed\":true,\"allowedNetworkHosts\":[],\"allowUnparsedNetwork\":false,\"allowedOutsidePaths\":[]}"));
      assertTrue(get(port, "/api/state").path("pendingSecretReads").isArray());
      assertTrue(get(port, "/api/state").path("pendingCommandApproval").isArray());
    }
  }

  private JsonNode post(int port, String path, String body) throws Exception {
    var response = send(port, path, body);
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private JsonNode get(int port, String path) throws Exception {
    var response = getRaw(port, path);
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private HttpResponse<String> getRaw(int port, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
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
