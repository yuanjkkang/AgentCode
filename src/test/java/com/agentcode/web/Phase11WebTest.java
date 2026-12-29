package com.agentcode.web;

import static org.junit.jupiter.api.Assertions.*;

import com.agentcode.config.ConfigLoader;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.AgentStep;
import com.agentcode.core.ChatMessage;
import com.agentcode.evaluation.TurnMetricsStore;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.model.ModelAdapter;
import com.agentcode.model.RoleModelConfig;
import com.agentcode.model.RoleModelSettings;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.SessionStore;
import com.agentcode.tools.DefaultTools;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Phase11WebTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final HttpClient CLIENT = HttpClient.newHttpClient();
  @TempDir Path temp;
  private Path cwd;
  private String previousHome;
  private AgentCodeWebServer server;
  private int port;

  @BeforeEach
  void setUp() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", temp.resolve("home").toString());
    cwd = Files.createDirectories(temp.resolve("ws")).toRealPath();
    Files.writeString(cwd.resolve("README.md"), "# 标题\n");
  }

  @AfterEach
  void tearDown() throws Exception {
    if (server != null) server.close();
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  private void start(RuntimeConfig config, ModelAdapter model) throws Exception {
    server = new AgentCodeWebServer(cwd, config, DefaultTools.create(), model, new PermissionManager(cwd));
    port = server.start(0);
  }

  private HttpResponse<String> call(String method, String path, String body) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .header("Content-Type", "application/json")
        .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode ok(String method, String path, String body) throws Exception {
    var response = call(method, path, body);
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private static RoleModelConfig role(String model, String url) { return new RoleModelConfig(model, url, null, null); }

  @Test
  void t9SettingsUpdateOnlyExploreRole() throws Exception {
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".agentcode/settings.json"), "{\"roles\":{\"explore\":{\"model\":\"proj\"}}}");
    start(RuntimeConfig.DEFAULTS.withRoles(new RoleModelSettings(role("proj", null), role("designer", null), null, null)),
        new MockModelAdapter());
    JsonNode saved = ok("POST", "/api/settings", "{\"reasoningEffort\":\"auto\",\"exploreModel\":\"fast\"}");
    assertEquals("auto", saved.path("reasoningEffort").asText());
    assertEquals("fast", saved.path("exploreModel").asText());
    saved = ok("POST", "/api/settings", "{\"maxRetries\":2}");
    assertEquals("auto", saved.path("reasoningEffort").asText());
    assertEquals("fast", saved.path("exploreModel").asText());
    assertEquals(400, call("POST", "/api/settings", "{\"reasoningEffort\":\"turbo\"}").statusCode());

    ok("POST", "/api/settings", "{\"exploreModel\":\"\"}");
    RuntimeConfig reloaded = new ConfigLoader().load(cwd);
    assertFalse(reloaded.roles().explore().configured());
    assertEquals("designer", reloaded.roles().design().model());
  }

  @Test
  void t9LockedExploreRole() throws Exception {
    start(RuntimeConfig.DEFAULTS.withRoles(RoleModelSettings.NONE.withExplore(role("fast", "https://example.test"))),
        new MockModelAdapter());
    assertTrue(ok("GET", "/api/settings", null).path("exploreModelLocked").asBoolean());
    ok("POST", "/api/settings", "{\"exploreModel\":\"fast\"}");
    assertEquals(400, call("POST", "/api/settings", "{\"exploreModel\":\"other\"}").statusCode());
  }

  @Test
  void t12MarkdownExtensionsAndFileLinks() throws Exception {
    Files.writeString(temp.resolve("outside.md"), "x");
    String html = MarkdownService.render("- [x] 完成\n\n见 https://example.com 和 README.md:3，以及 `README.md`。"
        + " missing.md ../outside.md\n\n```\nREADME.md\n```\n\n<script>alert(1)</script>", cwd);
    assertTrue(html.contains("checkbox"), html);
    assertTrue(html.contains("href=\"https://example.com\""), html);
    assertTrue(html.contains("data-path=\"README.md\"") && html.contains("data-line=\"3\""), html);
    assertEquals(2, html.split("file-ref", -1).length - 1, html);
    assertFalse(html.contains("<script>"));
    assertFalse(MarkdownService.render("README.md").contains("file-ref"));
  }

  @Test
  void t12ThrottleFlushesTailAndDropsAfterReset() throws Exception {
    List<String[]> out = new CopyOnWriteArrayList<>();
    StreamHtmlThrottle throttle = new StreamHtmlThrottle((delta, html) -> out.add(new String[] {delta, html}));
    throttle.append("**a");
    throttle.append("b**");
    assertNotNull(out.get(0)[1]);
    assertNull(out.get(1)[1]);
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (out.size() < 3 && System.nanoTime() < deadline) Thread.sleep(20);
    assertEquals("", out.get(2)[0]);
    assertTrue(out.get(2)[1].contains("<strong>ab</strong>"));

    throttle.reset();
    out.clear();
    throttle.append("c");
    throttle.append("d");
    throttle.reset();
    Thread.sleep(300);
    assertEquals(2, out.size());
    assertFalse(out.get(0)[1].contains("ab"));
  }

  @Test
  void t12ConfirmDocument() {
    assertTrue(AgentCodeWebServer.confirmDocument(cwd, "document", "README.md").path("documentHtml").asText().contains("<h1>"));
    assertTrue(AgentCodeWebServer.confirmDocument(cwd, "document", "gone.md").path("documentError").asText().contains("文件不存在"));
    assertTrue(AgentCodeWebServer.confirmDocument(cwd, "accept", "gone.md").isEmpty());
  }

  @Test
  void t12StreamingHtmlStaysLiveAndMetricsAttach() throws Exception {
    String answer = "**结论** 见 README.md";
    ModelAdapter model = new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> m) { return new AgentStep.AssistantStep(answer, AgentStep.Kind.FINAL, null); }
      @Override public AgentStep next(List<ChatMessage> m, AgentLoopListener l) {
        l.onAssistantDelta(answer);
        return next(m);
      }
    };
    start(RuntimeConfig.DEFAULTS, model);
    assertTrue(ok("GET", "/api/files/content?path=README.md", null).path("renderedHtml").asText().contains("<h1>"));
    assertTrue(call("GET", "/api/files/content?path=gone.md", null).body().contains("文件不存在"));
    assertEquals(200, call("GET", "/rich-content.js", null).statusCode());

    var events = CLIENT.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/events")).build(),
        HttpResponse.BodyHandlers.ofInputStream());
    CompletableFuture<JsonNode> live = CompletableFuture.supplyAsync(() -> {
      try (var reader = new BufferedReader(new InputStreamReader(events.body(), StandardCharsets.UTF_8))) {
        String line;
        while ((line = reader.readLine()) != null) {
          if (line.startsWith("data: ") && line.contains("\"assistant_delta\"")) return MAPPER.readTree(line.substring(6));
        }
      } catch (Exception ignored) { }
      return null;
    });
    String id = ok("POST", "/api/sessions", "{}").path("active").asText();
    ok("POST", "/api/sessions/" + id + "/messages", "{\"content\":\"处理一下\"}");
    assertTrue(live.get(5, TimeUnit.SECONDS).at("/payload/renderedHtml").asText().contains("<strong>"));
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (ok("GET", "/api/state", null).path("sessions").toString().contains("\"running\":true")
        && System.nanoTime() < deadline) Thread.sleep(20);

    for (JsonNode event : ok("GET", "/api/sessions/" + id + "/trace", null)) {
      if ("assistant_delta".equals(event.path("type").asText())) assertFalse(event.path("payload").has("renderedHtml"));
    }
    String persisted = Files.readString(cwd.resolve(".agentcode/evaluation/sessions/" + id + ".jsonl"));
    assertTrue(persisted.lines().filter(l -> l.contains("\"assistant_delta\"")).noneMatch(l -> l.contains("renderedHtml")));

    JsonNode transcript = ok("GET", "/api/sessions/" + id + "/transcript", null);
    JsonNode last = transcript.get(transcript.size() - 1);
    assertTrue(last.path("content").asText().startsWith(answer));
    assertTrue(last.path("renderedHtml").asText().contains("file-ref"));
    assertEquals(1, last.at("/turnMetrics/modelCalls").asInt());

    TurnMetricsStore store = new TurnMetricsStore(new SessionStore(cwd).sessionDirectory());
    assertEquals(1, store.read(id).size());
    ok("DELETE", "/api/sessions/" + id, null);
    assertTrue(store.read(id).isEmpty());
  }

  @Test
  void t14OldSessionWithoutMetricsLoads() throws Exception {
    new SessionStore(cwd).save("legacy01", List.of(new ChatMessage.UserMessage("旧问题"),
        new ChatMessage.AssistantMessage("旧回答 README.md")), 0);
    start(RuntimeConfig.DEFAULTS, new MockModelAdapter());
    String transcript = ok("GET", "/api/sessions/legacy01/transcript", null).toString();
    assertTrue(transcript.contains("旧回答") && transcript.contains("file-ref"), transcript);
    assertFalse(transcript.contains("turnMetrics"));
  }
}
