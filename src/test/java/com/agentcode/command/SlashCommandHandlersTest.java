package com.agentcode.command;

import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SlashCommandHandlersTest {
  @Test
  void todoAddAndListShareTheSameHandler() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-todo-handler");

    String added = SlashCommandHandlers.runTodo("/todo add write docs", cwd);
    String listed = SlashCommandHandlers.runTodo("/todo", cwd);

    assertTrue(added.contains("write docs"));
    assertTrue(listed.contains("write docs"));
  }

  @Test
  void memoryUsageErrorDoesNotCallTools() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-memory-handler");
    ToolRegistry tools = DefaultTools.create();
    PermissionManager permissions = new PermissionManager(cwd);

    String output = SlashCommandHandlers.runMemory(
        "/memory add incomplete", tools, new ToolContext(cwd, permissions));

    assertTrue(output.startsWith("Usage:"));
  }

  @Test
  void worktreeTextExplainsNonGitWorkspace() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-worktree-handler");

    String output = SlashCommandHandlers.worktreesText(cwd);

    assertTrue(output.contains("not a Git repository"));
  }
}
