package com.agentcode;

import com.agentcode.manage.ManagementStore;
import com.agentcode.mcp.FakeMcpServer;
import com.agentcode.mcp.McpService;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpServiceTest {
  @Test
  void readsConfiguredServers() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-home");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    var entry = config.putObject("local");
    entry.put("command", "node");
    entry.putArray("args").add("server.js");
    store.writeMcp(config);

    var servers = new McpService(store).configuredServers();

    assertEquals(1, servers.size());
    assertEquals("local", servers.getFirst().name());
    assertEquals("auto", servers.getFirst().protocol());
  }

  @Test
  void readsWrappedUserMcpServersConfig() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-wrapped-home");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    var entry = config.putObject("mcpServers").putObject("wrapped");
    entry.put("command", "node");
    entry.putArray("args").add("wrapped.js");
    store.writeMcp(config);

    var servers = new McpService(store).configuredServers();

    assertEquals(1, servers.size());
    assertEquals("wrapped", servers.getFirst().name());
    assertEquals("wrapped.js", servers.getFirst().args().getFirst());
  }

  @Test
  void normalizesConfiguredProtocols() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-protocol-home");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    var stdio = config.putObject("stdio");
    stdio.put("protocol", "stdio");
    stdio.put("command", "node");
    var newline = config.putObject("newline");
    newline.put("protocol", "newline-json");
    newline.put("command", "node");
    store.writeMcp(config);

    var servers = new McpService(store).configuredServers();

    assertEquals("auto", servers.getFirst().protocol());
    assertEquals("newline-json", servers.get(1).protocol());
    assertEquals(java.util.List.of("content-length", "newline-json"), McpService.protocolCandidates("auto"));
    assertEquals(java.util.List.of("content-length"), McpService.protocolCandidates("content-length"));
  }

  @Test
  void readsConfiguredServerEnvironment() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-env-home");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    var entry = config.putObject("local");
    entry.put("command", "node");
    var env = entry.putObject("env");
    env.put("TOKEN", "abc");
    env.put("LITERAL", "$THIS_ENV_VAR_SHOULD_NOT_EXIST_FOR_AGENTCODE_TESTS");
    store.writeMcp(config);

    var server = new McpService(store).configuredServers().getFirst();

    assertEquals("abc", server.env().get("TOKEN"));
    assertEquals("$THIS_ENV_VAR_SHOULD_NOT_EXIST_FOR_AGENTCODE_TESTS", server.env().get("LITERAL"));
  }

  @Test
  void injectsStoredTokenIntoServerEnvironment() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-token-env-home");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    var entry = config.putObject("local");
    entry.put("command", "node");
    store.writeMcp(config);
    var tokens = store.readMcpTokens();
    tokens.put("local", "token-value");
    store.writeMcpTokens(tokens);

    var server = new McpService(store).configuredServers().getFirst();

    assertEquals("token-value", server.env().get("MCP_BEARER_TOKEN"));
    assertEquals("token-value", server.env().get("MCP_AUTH_TOKEN"));
  }

  @Test
  void explicitEnvironmentDoesNotGetOverwrittenByStoredToken() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-token-explicit-env-home");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    var entry = config.putObject("local");
    entry.put("command", "node");
    entry.putObject("env").put("MCP_BEARER_TOKEN", "explicit");
    store.writeMcp(config);
    var tokens = store.readMcpTokens();
    tokens.put("local", "token-value");
    store.writeMcpTokens(tokens);

    var server = new McpService(store).configuredServers().getFirst();

    assertEquals("explicit", server.env().get("MCP_BEARER_TOKEN"));
    assertEquals("token-value", server.env().get("MCP_AUTH_TOKEN"));
  }

  @Test
  void mergesProjectMcpJsonAndLetsProjectOverrideUserConfig() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-project-home");
    java.nio.file.Path cwd = Files.createTempDirectory("agentcode-mcp-project");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    var user = config.putObject("shared");
    user.put("command", "node");
    user.putArray("args").add("user.js");
    store.writeMcp(config);
    Files.writeString(cwd.resolve(".mcp.json"), """
        {
          "mcpServers": {
            "shared": { "command": "node", "args": ["project.js"] },
            "project": { "command": "python", "args": ["server.py"] }
          }
        }
        """);

    var servers = new McpService(store, cwd).configuredServers();

    assertEquals(2, servers.size());
    assertEquals("shared", servers.getFirst().name());
    assertEquals("project.js", servers.getFirst().args().getFirst());
    assertEquals("project", servers.get(1).name());
    assertEquals("server.py", servers.get(1).args().getFirst());
  }

  @Test
  void agentcodeMcpJsonOverridesUserAndDotMcpJson() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-agentcode-home");
    java.nio.file.Path cwd = Files.createTempDirectory("agentcode-mcp-agentcode-project");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    var user = config.putObject("shared");
    user.put("command", "node");
    user.putArray("args").add("user.js");
    store.writeMcp(config);
    Files.writeString(cwd.resolve(".mcp.json"), """
        { "mcpServers": { "shared": { "command": "node", "args": ["dot.js"] } } }
        """);
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".agentcode").resolve("mcp.json"), """
        { "mcpServers": { "shared": { "command": "node", "args": ["agentcode.js"] } } }
        """);

    var servers = new McpService(store, cwd).configuredServers();

    assertEquals(1, servers.size());
    assertEquals("agentcode.js", servers.getFirst().args().getFirst());
  }

  @Test
  void invalidIgnoreFileKeepsOnlyUserServers() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-ignore-home");
    java.nio.file.Path cwd = Files.createTempDirectory("agentcode-mcp-ignore-project");
    System.setProperty("agentcode.home", home.toString());
    ManagementStore store = new ManagementStore();
    var config = store.readMcp();
    config.putObject("user").put("command", "node");
    store.writeMcp(config);
    Files.writeString(cwd.resolve(".mcp.json"), """
        { "mcpServers": { "project": { "command": "python" } } }
        """);
    Files.writeString(cwd.resolve(".agentcodeignore"), "[\n");

    var merged = new McpService(store, cwd).merge();

    assertEquals(1, merged.servers().size());
    assertEquals("user", merged.servers().getFirst().name());
  }

  @Test
  void invalidUserMcpJsonRecordsErrorAndLoadsNoUserServers() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-bad-user-home");
    java.nio.file.Path cwd = Files.createTempDirectory("agentcode-mcp-bad-user-project");
    System.setProperty("agentcode.home", home.toString());
    Files.writeString(home.resolve("mcp.json"), "{");
    Files.writeString(cwd.resolve(".mcp.json"), """
        { "mcpServers": { "project": { "command": "python" } } }
        """);

    var merged = new McpService(new ManagementStore(), cwd).merge();

    assertEquals(1, merged.servers().size());
    assertEquals("project", merged.servers().getFirst().name());
    assertTrue(merged.errors().stream().anyMatch(error -> error.contains("用户 mcp.json")),
        merged.errors().toString());
  }

  @Test
  void invalidProjectCodeautoMcpJsonRecordsReadablePath() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-bad-project-home");
    java.nio.file.Path cwd = Files.createTempDirectory("agentcode-mcp-bad-project");
    System.setProperty("agentcode.home", home.toString());
    Files.createDirectories(cwd.resolve(".agentcode"));
    Files.writeString(cwd.resolve(".agentcode").resolve("mcp.json"), "{");

    var merged = new McpService(new ManagementStore(), cwd).merge();

    assertTrue(merged.errors().stream().anyMatch(error -> error.contains(".agentcode/mcp.json")),
        merged.errors().toString());
  }

  @Test
  void failedServerDoesNotHideOtherToolsAndStatusKeepsReason() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-partial-home");
    java.nio.file.Path cwd = Files.createTempDirectory("agentcode-mcp-partial-project");
    System.setProperty("agentcode.home", home.toString());
    var script = FakeMcpServer.write(cwd);
    Files.writeString(cwd.resolve(".mcp.json"), """
        {
          "mcpServers": {
            "good": { "command": "node", "args": ["%s"], "protocol": "content-length" },
            "bad": { "command": "agentcode-missing-mcp-server" }
          }
        }
        """.formatted(script.toAbsolutePath()));

    var service = new McpService(new ManagementStore(), cwd);
    var tools = service.createBackedTools();
    var status = service.status();

    assertTrue(tools.stream().anyMatch(tool -> tool.name().equals("mcp_good_echo")), tools.toString());
    assertFalse(tools.stream().anyMatch(tool -> tool.name().startsWith("mcp_bad_")));
    assertTrue(status.statuses().stream().anyMatch(item -> "good".equals(item.name()) && item.ok()));
    assertTrue(status.statuses().stream().anyMatch(item ->
        "bad".equals(item.name()) && !item.ok() && item.error() != null && !item.error().isBlank()),
        status.statuses().toString());
  }

  @Test
  void relativeScriptStartsFromExecutionWorkspace() throws Exception {
    java.nio.file.Path home = Files.createTempDirectory("agentcode-mcp-relative-home");
    java.nio.file.Path cwd = Files.createTempDirectory("agentcode-mcp-relative-project");
    System.setProperty("agentcode.home", home.toString());
    FakeMcpServer.write(cwd);
    Files.writeString(cwd.resolve(".mcp.json"), """
        {
          "mcpServers": {
            "local": { "command": "node", "args": ["fake-mcp-server.js"], "protocol": "content-length" }
          }
        }
        """);

    var status = new McpService(new ManagementStore(), cwd).status();

    assertTrue(status.statuses().stream().anyMatch(item -> "local".equals(item.name()) && item.ok()),
        status.statuses().toString());
  }
}
