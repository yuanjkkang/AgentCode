package com.agentcode.mcp;

import com.agentcode.permissions.PermissionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;
import com.agentcode.cli.AgentCodeCli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpServeServerTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private String previousHome;

  @BeforeEach
  void isolateHome() throws Exception {
    previousHome = System.getProperty("agentcode.home");
    System.setProperty("agentcode.home", Files.createTempDirectory("agentcode-mcp-serve-home").toString());
  }

  @AfterEach
  void restoreHome() {
    if (previousHome == null) System.clearProperty("agentcode.home");
    else System.setProperty("agentcode.home", previousHome);
  }

  @Test
  void toolsListOnlyContainsReadOnlyTools() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mcp-list");
    JsonNode result = call(cwd, "tools/list", MAPPER.createObjectNode()).path("result");
    List<String> names = new ArrayList<>();
    result.path("tools").forEach(item -> names.add(item.path("name").asText()));
    assertEquals(List.of("list_files", "grep_files", "glob_files", "read_file",
        "find_definition", "find_references", "find_implementations",
        "git_status", "git_diff", "git_log"), names);
  }

  @Test
  void readFileReturnsAllowedContentAndRejectsEnv() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mcp-read");
    Files.writeString(cwd.resolve("hello.txt"), "visible-text\n");
    Files.writeString(cwd.resolve(".env"), "TOKEN=placeholder-not-a-real-secret\n");

    JsonNode ok = callTool(cwd, "read_file", MAPPER.createObjectNode().put("path", "hello.txt"));
    assertFalse(ok.path("isError").asBoolean(), ok.toString());
    assertTrue(ok.toString().contains("visible-text"), ok.toString());

    JsonNode denied = callTool(cwd, "read_file", MAPPER.createObjectNode().put("path", ".env"));
    assertTrue(denied.path("isError").asBoolean(), denied.toString());
    assertFalse(denied.toString().contains("placeholder-not-a-real-secret"), denied.toString());
  }

  @Test
  void searchWithContextIsAvailable() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mcp-context");
    Files.writeString(cwd.resolve("App.java"), "class App {}\n// neighbour\n");
    JsonNode result = callTool(cwd, "grep_files",
        MAPPER.createObjectNode().put("pattern", "class App").put("withContext", true));
    assertTrue(result.toString().contains("neighbour"), result.toString());
  }

  @Test
  void t22SubdirectorySearchReturnsWorkspaceRelativePath() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mcp-grep");
    Files.createDirectories(cwd.resolve("src/main"));
    Files.writeString(cwd.resolve("src/main/App.java"), "class App {}\n");
    JsonNode result = callTool(cwd, "grep_files",
        MAPPER.createObjectNode().put("pattern", "class App").put("path", "src/main"));
    assertFalse(result.path("isError").asBoolean(), result.toString());
    assertTrue(result.toString().contains("src/main/App.java:1:"), result.toString());
  }

  @Test
  void writeAndCommandAreDeniedWithoutSavedAllowAndLeaveWorkspaceUnchanged() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mcp-deny");
    Path file = cwd.resolve("hello.txt");
    Files.writeString(file, "before");

    JsonNode write = callTool(cwd, "write_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"));
    JsonNode command = callTool(cwd, "run_command",
        MAPPER.createObjectNode().put("command", "echo hi"));

    assertTrue(write.path("isError").asBoolean(), write.toString());
    assertTrue(command.path("isError").asBoolean(), command.toString());
    assertTrue(write.toString().contains("交互会话") || write.toString().contains("允许规则"), write.toString());
    assertEquals("before", Files.readString(file));
  }

  @Test
  void savedEditAllowCanWriteWithoutInteractiveConsole() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mcp-saved-write");
    Path file = cwd.resolve("hello.txt");
    Files.writeString(file, "before");
    Path storeFile = Files.createTempFile("permissions-mcp-serve", ".json");
    PermissionStore store = new PermissionStore(storeFile);
    PermissionStore.Data data = new PermissionStore.Data();
    data.allowedEditPatterns.add(file.toAbsolutePath().normalize().toString());
    store.write(data);

    JsonNode written = callTool(new McpServeServer(cwd, store), "write_file",
        MAPPER.createObjectNode().put("path", "hello.txt").put("content", "after"));
    assertFalse(written.path("isError").asBoolean(), written.toString());
    assertEquals("after", Files.readString(file));
  }

  @Test
  void invalidCwdFailsBeforeWaiting() {
    assertThrows(IllegalArgumentException.class,
        () -> McpServeLaunch.resolveWorkingDirectory("/path/that/does/not/exist-agentcode", null));
  }

  @Test
  void mcpHelpListsServe() {
    var output = new java.io.StringWriter();
    new CommandLine(new AgentCodeCli()).setOut(new java.io.PrintWriter(output))
        .execute("mcp", "--help");
    assertTrue(output.toString().contains("serve"), output.toString());
  }

  private static JsonNode callTool(Path cwd, String name, ObjectNode arguments) throws Exception {
    return callTool(new McpServeServer(cwd), name, arguments);
  }

  private static JsonNode callTool(McpServeServer server, String name, ObjectNode arguments) throws Exception {
    ObjectNode params = MAPPER.createObjectNode().put("name", name);
    params.set("arguments", arguments);
    return call(server, "tools/call", params).path("result");
  }

  private static JsonNode call(Path cwd, String method, ObjectNode params) throws Exception {
    return call(new McpServeServer(cwd), method, params);
  }

  private static JsonNode call(McpServeServer server, String method, ObjectNode params) throws Exception {
    ObjectNode request = MAPPER.createObjectNode();
    request.put("jsonrpc", "2.0");
    request.put("id", 1);
    request.put("method", method);
    request.set("params", params);
    ByteArrayInputStream in = new ByteArrayInputStream(
        (request + "\n").getBytes(StandardCharsets.UTF_8));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    server.serve(in, out);
    String line = out.toString(StandardCharsets.UTF_8).trim();
    return MAPPER.readTree(line);
  }
}
