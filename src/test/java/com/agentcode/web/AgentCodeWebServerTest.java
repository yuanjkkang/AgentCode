package com.agentcode.web;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.ChatMessage;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.SessionStore;
import com.agentcode.tools.DefaultTools;
import com.agentcode.todo.TodoStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCodeWebServerTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateAgentCodeHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-web-test-home").toString());
  }

  @AfterEach
  void restoreAgentCodeHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void reusesTheOnlyBlankRootSession() throws Exception {
    var cwd = Files.createTempDirectory("agentcode-web-session");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      JsonNode first = postSession(port);
      JsonNode second = postSession(port);

      assertEquals(first.path("active").asText(), second.path("active").asText());
      assertEquals(1, second.path("sessions").size());
    }
  }

  @Test
  void refusesToDeleteAParentUntilItsChildIsDeleted() throws Exception {
    var cwd = Files.createTempDirectory("agentcode-web-delete-tree");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      String parentId = postSession(port).path("active").asText();
      JsonNode forked = request(port, "/api/sessions/" + parentId + "/fork", "POST",
          "{\"isolated\":false,\"title\":\"child\"}");
      String childId = forked.path("active").asText();

      assertEquals(409, deleteStatus(port, "/api/sessions/" + parentId));
      delete(port, "/api/sessions/" + childId);
      JsonNode deletedParent = delete(port, "/api/sessions/" + parentId);
      assertEquals(0, deletedParent.path("sessions").size());
    }
  }

  @Test
  void isolatedForkBindsARealWorktreeAndExposesItInState() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-worktree");
    git(cwd, "init");
    git(cwd, "config", "user.email", "test@agentcode.local");
    git(cwd, "config", "user.name", "AgentCode Test");
    Files.writeString(cwd.resolve("README.md"), "root\n");
    git(cwd, "add", "README.md");
    git(cwd, "commit", "-m", "initial");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      String parentId = postSession(port).path("active").asText();
      JsonNode forked = request(port, "/api/sessions/" + parentId + "/fork", "POST",
          "{\"isolated\":true,\"title\":\"manual session\",\"branchName\":\"feature/manual-web\"}");
      String childId = forked.path("active").asText();
      JsonNode child = findSession(forked, childId);

      assertEquals(parentId, child.path("parentSessionId").asText());
      assertEquals("manual session", child.path("title").asText());
      assertEquals("agentcode/feature/manual-web", child.path("gitBranch").asText());
      assertTrue(child.path("worktreeAvailable").asBoolean());
      Path worktreePath = Path.of(child.path("worktreePath").asText());
      assertTrue(Files.isDirectory(worktreePath));
      assertEquals(2, forked.path("worktrees").size());
      Files.writeString(worktreePath.resolve("child-only.txt"), "isolated");
      JsonNode content = get(port, "/api/files/content?sessionId=" + childId + "&path=child-only.txt");
      assertEquals("isolated", content.path("content").asText());
      new TodoStore(worktreePath).add("worktree todo", "testing worktree todo");
      JsonNode todos = get(port, "/api/todos?sessionId=" + childId);
      assertEquals("worktree todo", todos.path("groups").get(0).path("entries").get(0).path("content").asText());
      git(cwd, "worktree", "remove", "--force", worktreePath.toString());
      assertEquals(409, requestStatus(port, "/api/sessions/" + childId + "/messages",
          "{\"content\":\"must not fall back\"}"));
      JsonNode deleted = delete(port, "/api/sessions/" + childId);
      assertTrue(findSessionOrNull(deleted, childId) == null);
    }
  }

  @Test
  void deletingLegacyIsolatedSessionKeepsWorktreeAndReturnsCleanupNotice() throws Exception {
    Path cwd = CanonicalPath.resolve(Files.createTempDirectory("agentcode-web-legacy-worktree"));
    git(cwd, "init");
    git(cwd, "config", "user.email", "test@agentcode.local");
    git(cwd, "config", "user.name", "AgentCode Test");
    Files.writeString(cwd.resolve("README.md"), "root\n");
    git(cwd, "add", "README.md");
    git(cwd, "commit", "-m", "initial");
    Path legacyPath = RuntimeConfig.homeDir().resolve("worktrees").resolve("legacy-web");
    Files.createDirectories(legacyPath.getParent());
    git(cwd, "worktree", "add", "-b", "codeauto/legacy-web", legacyPath.toString(), "HEAD");
    SessionStore store = new SessionStore(cwd);
    store.save("parent01", List.of(new ChatMessage.UserMessage("parent")), 0);
    store.createFork("child01", "parent01", 1, "legacy isolated",
        List.of(new ChatMessage.UserMessage("parent")), 0,
        legacyPath.toString(), "codeauto/legacy-web", gitOutput(cwd, "rev-parse", "HEAD"));

    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      JsonNode state = get(port, "/api/state");
      assertFalse(state.has("legacyNameNotice"), state.toString());
      assertTrue(findSession(state, "child01").path("worktreeAvailable").asBoolean());

      JsonNode deleted = delete(port, "/api/sessions/child01");
      assertTrue(findSessionOrNull(deleted, "child01") == null);
      assertTrue(deleted.path("notice").asText().contains("旧工作区需自行用 Git 清理"), deleted.toString());
      assertTrue(Files.isDirectory(legacyPath));
    }
  }

  @Test
  void exposesScopedGitStatusDiffStageCommitAndPushProtection() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-git-actions");
    git(cwd, "init");
    git(cwd, "config", "user.email", "test@agentcode.local");
    git(cwd, "config", "user.name", "AgentCode Test");
    Files.writeString(cwd.resolve("README.md"), "root\n");
    git(cwd, "add", "README.md");
    git(cwd, "commit", "-m", "initial");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();
      Files.writeString(cwd.resolve("web-change.txt"), "from web\n");

      JsonNode status = get(port, "/api/sessions/" + sessionId + "/git/status");
      JsonNode pending = gitFile(status, "web-change.txt");
      assertTrue(pending != null, "工作区变更应包含 web-change.txt");
      assertTrue(pending.path("unstaged").asBoolean() || pending.path("untracked").asBoolean(),
          "web-change.txt 应为未暂存或未跟踪状态");
      JsonNode diff = get(port, "/api/sessions/" + sessionId
          + "/git/diff?path=web-change.txt&staged=false");
      assertTrue(diff.path("diff").asText().contains("from web"));
      JsonNode staged = request(port, "/api/sessions/" + sessionId + "/git/stage", "POST",
          "{\"paths\":[\"web-change.txt\"]}");
      JsonNode stagedFile = gitFile(staged, "web-change.txt");
      assertTrue(stagedFile != null && stagedFile.path("staged").asBoolean(), "web-change.txt 应已暂存");
      JsonNode committed = request(port, "/api/sessions/" + sessionId + "/git/commit", "POST",
          "{\"message\":\"web commit\"}");
      assertTrue(gitFile(committed, "web-change.txt") == null, "提交后 web-change.txt 不应再出现在变更列表");
      assertEquals(409, requestStatus(port, "/api/sessions/" + sessionId + "/git/push", "{}"));
    }
  }

  @Test
  void webTurnSendsProjectInstructionsInsteadOfStubPrompt() throws Exception {
    var cwd = Files.createTempDirectory("agentcode-web-agents-prompt");
    Files.writeString(cwd.resolve("AGENTS.md"), "WEB_AGENTS_RULE_MUST_APPEAR");
    Files.writeString(cwd.resolve("CLAUDE.md"), "WEB_CLAUDE_RULE_MUST_APPEAR");
    Files.writeString(cwd.resolve("Greeter.java"), """
        package com.demo;
        public class Greeter {
          public String greet(String name) { return name; }
        }
        """);
    java.util.concurrent.atomic.AtomicReference<String> seen = new java.util.concurrent.atomic.AtomicReference<>();
    com.agentcode.model.ModelAdapter model = messages -> {
      if (!messages.isEmpty() && messages.getFirst() instanceof com.agentcode.core.ChatMessage.SystemMessage system) {
        seen.set(system.content());
      }
      return new com.agentcode.core.AgentStep.AssistantStep("ok", com.agentcode.core.AgentStep.Kind.FINAL, null);
    };
    try (var server = productionServer(cwd, model)) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();
      assertEquals(200, requestStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"follow project rules\"}"));
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
      while (seen.get() == null && System.nanoTime() < deadline) Thread.sleep(20);
      String prompt = seen.get();
      assertTrue(prompt != null && prompt.contains("WEB_AGENTS_RULE_MUST_APPEAR"), String.valueOf(prompt));
      assertTrue(prompt.contains("WEB_CLAUDE_RULE_MUST_APPEAR"), prompt);
      assertTrue(prompt.contains("Repository map"), prompt);
      assertTrue(!prompt.contains("You are AgentCode, a careful coding assistant"), prompt);
    }
  }

  @Test
  void mcpStatusEndpointReturnsSessionWorkspaceAndHidesMissingSessions() throws Exception {
    var cwd = Files.createTempDirectory("agentcode-web-mcp-status");
    Files.writeString(cwd.resolve(".mcp.json"), """
        { "mcpServers": { "docs": { "command": "agentcode-missing-mcp-server" } } }
        """);
    try (var server = productionServer(cwd, new MockModelAdapter())) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();
      JsonNode status = get(port, "/api/sessions/" + sessionId + "/mcp");
      assertEquals(cwd.toRealPath().toString(),
          java.nio.file.Path.of(status.path("executionCwd").asText()).toRealPath().toString());
      assertTrue(status.path("servers").isArray());
      assertTrue(status.toString().contains("docs"), status.toString());
      assertTrue(status.path("servers").get(0).path("ok").asBoolean() == false, status.toString());
      assertTrue(!status.path("servers").get(0).path("error").asText("").isBlank(), status.toString());
      assertTrue(!status.toString().toLowerCase().contains("token"));
      var missing = HttpClient.newHttpClient().send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions/missing/mcp")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(404, missing.statusCode());
    }
  }

  @Test
  void failedTestAppearsAsSeparateTraceEvent() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-test-result");
    Path mvn = cwd.resolve("mvn");
    Files.writeString(mvn, """
        #!/bin/sh
        echo 'Tests run: 2, Failures: 1'
        echo 'FAILURE expected'
        exit 1
        """);
    Files.setPosixFilePermissions(mvn, java.util.EnumSet.of(
        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();
      assertEquals(200, requestStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"run ./mvn test\"}"));
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
      JsonNode trace = MAPPER.createObjectNode();
      while (System.nanoTime() < deadline) {
        trace = get(port, "/api/sessions/" + sessionId + "/trace");
        if (trace.toString().contains("test_result")) break;
        Thread.sleep(20);
      }
      assertTrue(trace.toString().contains("test_result"), trace.toString());
      assertTrue(trace.toString().contains("测试失败"), trace.toString());
    }
  }

  @Test
  void editThenAutoVerifyAppearsAsVerifyResult() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-web-verify");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    Files.writeString(cwd.resolve("pom.xml"), "<project></project>");
    Path mvnw = cwd.resolve("mvnw");
    Files.writeString(mvnw, """
        #!/bin/sh
        echo 'Tests run: 1, Failures: 0'
        exit 0
        """);
    Files.setPosixFilePermissions(mvnw, java.util.EnumSet.of(
        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
    com.agentcode.model.ModelAdapter model = messages -> {
      boolean wrote = messages.stream().anyMatch(message ->
          message instanceof com.agentcode.core.ChatMessage.ToolResultMessage);
      if (!wrote) {
        return new com.agentcode.core.AgentStep.ToolCallsStep(
            List.of(new com.agentcode.core.ToolCall("toolu_write", "write_file",
                MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"))),
            "准备改文件",
            com.agentcode.core.AgentStep.ContentKind.PROGRESS,
            null);
      }
      return new com.agentcode.core.AgentStep.AssistantStep("已经改完", com.agentcode.core.AgentStep.Kind.FINAL, null);
    };
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        model, new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();
      request(port, "/api/sessions/" + sessionId + "/mode", "POST", "{\"mode\":\"EDIT_TURN\"}");
      assertEquals(200, requestStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"改 hello.txt\"}"));
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
      JsonNode trace = MAPPER.createObjectNode();
      boolean reviewAccepted = false;
      while (System.nanoTime() < deadline) {
        JsonNode state = get(port, "/api/state");
        if (!reviewAccepted && state.path("pendingReviews").isArray() && state.path("pendingReviews").size() > 0) {
          String reviewId = state.path("pendingReviews").get(0).path("id").asText();
          request(port, "/api/reviews/" + reviewId, "POST", "{\"accepted\":true}");
          reviewAccepted = true;
        }
        trace = get(port, "/api/sessions/" + sessionId + "/trace");
        if (trace.toString().contains("verify_result")) break;
        Thread.sleep(20);
      }
      assertTrue(trace.toString().contains("verify_start"), trace.toString());
      assertTrue(trace.toString().contains("verify_result"), trace.toString());
      assertTrue(trace.toString().contains("验证通过"), trace.toString());
    }
  }

  @Test
  void firstMessageCompletesAndIsPersistedForAWebDraft() throws Exception {
    var cwd = Files.createTempDirectory("agentcode-web-first-message");
    try (var server = new AgentCodeWebServer(cwd, RuntimeConfig.DEFAULTS, DefaultTools.create(),
        new MockModelAdapter(), new PermissionManager(cwd))) {
      int port = server.start(0);
      String sessionId = postSession(port).path("active").asText();
      assertEquals(200, requestStatus(port, "/api/sessions/" + sessionId + "/messages",
          "{\"content\":\"请回复一句测试\"}"));
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
      JsonNode transcript = MAPPER.createArrayNode();
      while (System.nanoTime() < deadline) {
        transcript = get(port, "/api/sessions/" + sessionId + "/transcript");
        if (transcript.toString().contains("Mock") || transcript.size() > 2) break;
        Thread.sleep(20);
      }
      assertTrue(transcript.size() > 2, "首条消息应在 Web 会话中收到 Agent 回复");
    }
  }

  private static AgentCodeWebServer productionServer(Path cwd, com.agentcode.model.ModelAdapter model) {
    var services = com.agentcode.tools.WorkspaceServices.createDefault(cwd);
    var catalog = new com.agentcode.mcp.SessionMcpCatalog();
    var tools = DefaultTools.create(services, catalog);
    var assembler = new com.agentcode.instructions.SystemPromptAssembler(services.repoMapService());
    var workspace = new AgentCodeWebServer.Workspace(
        cwd, RuntimeConfig.DEFAULTS, tools, model, new PermissionManager(cwd),
        services.checkpointService(), assembler, services.repoMapService(), catalog);
    return new AgentCodeWebServer(workspace, selected -> workspace);
  }

  private JsonNode postSession(int port) throws Exception {
    return request(port, "/api/sessions", "POST", "{}");
  }

  private JsonNode request(int port, String path, String method, String body) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .header("Content-Type", "application/json")
        .method(method, HttpRequest.BodyPublishers.ofString(body))
        .build();
    var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), response.body());
    return MAPPER.readTree(response.body());
  }

  private JsonNode get(int port, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build();
    var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode());
    return MAPPER.readTree(response.body());
  }

  private JsonNode delete(int port, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).DELETE().build();
    var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode());
    return MAPPER.readTree(response.body());
  }

  private int requestStatus(int port, String path, String body) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
  }

  private int deleteStatus(int port, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).DELETE().build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
  }

  private static JsonNode findSession(JsonNode state, String id) {
    JsonNode found = findSessionOrNull(state, id);
    if (found != null) return found;
    throw new AssertionError("session not found: " + id);
  }

  private static JsonNode findSessionOrNull(JsonNode state, String id) {
    for (JsonNode session : state.path("sessions")) if (id.equals(session.path("id").asText())) return session;
    return null;
  }

  private static JsonNode gitFile(JsonNode status, String path) {
    for (JsonNode file : status.path("files")) if (path.equals(file.path("path").asText())) return file;
    return null;
  }

  private static void git(Path cwd, String... args) throws Exception {
    String[] command = new String[args.length + 1];
    command[0] = "git";
    System.arraycopy(args, 0, command, 1, args.length);
    Process process = new ProcessBuilder(command).directory(cwd.toFile()).inheritIO().start();
    assertEquals(0, process.waitFor());
  }

  private static String gitOutput(Path cwd, String... args) throws Exception {
    String[] command = new String[args.length + 1];
    command[0] = "git";
    System.arraycopy(args, 0, command, 1, args.length);
    Process process = new ProcessBuilder(command).directory(cwd.toFile()).start();
    String stdout = new String(process.getInputStream().readAllBytes()).trim();
    String stderr = new String(process.getErrorStream().readAllBytes());
    assertEquals(0, process.waitFor(), stderr);
    return stdout;
  }
}
