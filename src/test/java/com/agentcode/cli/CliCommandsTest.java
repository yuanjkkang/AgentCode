package com.agentcode.cli;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.AgentLoop;
import com.agentcode.manage.ManagementStore;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliCommandsTest {
  @Test
  void helpCommandPrintsKnownSlashCommands() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-help");
    PermissionManager permissions = new PermissionManager(cwd);
    var tools = DefaultTools.create();
    var session = new CliSession(cwd, permissions,
        new AgentLoop(new MockModelAdapter(), tools, new ToolContext(cwd, permissions), 4));

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    PrintStream original = System.out;
    try {
      System.setOut(new PrintStream(output));
      CliCommands.Result result = CliCommands.execute(
          "/help", session, tools, new MockModelAdapter(), RuntimeConfig.DEFAULTS, cwd);
      assertEquals(CliCommands.Result.HANDLED, result);
    } finally {
      System.setOut(original);
    }

    String text = output.toString();
    assertTrue(text.contains("/help"));
    assertTrue(text.contains("/compact"));
    assertTrue(text.contains("/exit"));
  }

  @Test
  void plainTextIsNotTreatedAsCommand() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-plain");
    PermissionManager permissions = new PermissionManager(cwd);
    var tools = DefaultTools.create();
    var session = new CliSession(cwd, permissions,
        new AgentLoop(new MockModelAdapter(), tools, new ToolContext(cwd, permissions), 4));

    assertEquals(CliCommands.Result.NOT_COMMAND, CliCommands.execute(
        "please list files", session, tools, new MockModelAdapter(), RuntimeConfig.DEFAULTS, cwd));
  }

  @Test
  void mcpCommandListsBoundWorktreeServersAndFailureReason() throws Exception {
    Path home = Files.createTempDirectory("agentcode-cli-mcp-home");
    Path project = Files.createTempDirectory("agentcode-cli-mcp-project");
    Path worktree = Files.createTempDirectory("agentcode-cli-mcp-worktree");
    System.setProperty("agentcode.home", home.toString());
    Files.writeString(project.resolve(".mcp.json"), """
        { "mcpServers": { "root-only": { "command": "agentcode-missing-root-mcp" } } }
        """);
    Files.writeString(worktree.resolve(".mcp.json"), """
        { "mcpServers": { "tree-docs": { "command": "agentcode-missing-tree-mcp" } } }
        """);
    PermissionManager permissions = new PermissionManager(project);
    var tools = DefaultTools.create();
    var session = new CliSession(project, permissions,
        new AgentLoop(new MockModelAdapter(), tools, new ToolContext(project, permissions), 4));
    session.workspace = worktree;
    SessionMcpCatalog catalog = new SessionMcpCatalog(new ManagementStore());

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    PrintStream original = System.out;
    try {
      System.setOut(new PrintStream(output));
      CliCommands.Result result = CliCommands.execute(
          "/mcp", session, tools, new MockModelAdapter(), RuntimeConfig.DEFAULTS, project, catalog);
      assertEquals(CliCommands.Result.HANDLED, result);
    } finally {
      System.setOut(original);
    }

    String text = output.toString();
    assertTrue(text.contains("tree-docs"), text);
    assertTrue(text.contains("error"), text);
    assertTrue(!text.contains("root-only"), text);
  }
}
