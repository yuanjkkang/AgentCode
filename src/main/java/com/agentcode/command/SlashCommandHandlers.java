package com.agentcode.command;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.git.GitWorktreeService;
import com.agentcode.todo.TodoStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolRegistry;
import java.nio.file.Path;

/**
 * CLI 与 TUI 共用的斜杠命令处理。
 *
 * <p>这里只返回文本结果，不负责打印或写入会话记录。
 */
public final class SlashCommandHandlers {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private SlashCommandHandlers() {
  }

  public static String runTodo(String input, Path cwd) {
    TodoStore store = new TodoStore(cwd);
    String rest = input.equals("/todo") ? "list" : input.substring("/todo ".length()).trim();
    if (rest.equals("list") || rest.equals("active")) {
      return formatTodos(store, rest.equals("active"));
    }
    if (rest.startsWith("add ")) {
      String content = rest.substring("add ".length()).trim();
      if (content.isBlank()) return "Usage: /todo add <content>";
      var entry = store.add(content, content);
      return "Added todo " + entry.id() + " in group " + entry.groupId() + ": " + entry.content();
    }
    if (rest.startsWith("done ")) {
      String id = rest.substring("done ".length()).trim();
      var updated = store.update(id, "completed", null);
      if (updated == null) return "Todo not found: " + id;
      return "Completed todo " + id + ": " + updated.content();
    }
    if (rest.startsWith("undo ")) {
      String id = rest.substring("undo ".length()).trim();
      var updated = store.update(id, "pending", null);
      if (updated == null) return "Todo not found: " + id;
      return "Reset todo " + id + " to pending: " + updated.content();
    }
    if (rest.startsWith("delete ")) {
      String id = rest.substring("delete ".length()).trim();
      return store.delete(id) ? "Deleted todo " + id : "Todo not found: " + id;
    }
    if (rest.equals("clear")) {
      return "Cleared " + store.clearCompleted() + " completed todo(s)";
    }
    return "Usage: /todo [list|active] | /todo add <content> | /todo done <id> | /todo undo <id> | /todo delete <id> | /todo clear";
  }

  public static String runMemory(String input, ToolRegistry tools, ToolContext context) {
    String rest = input.equals("/memory") ? "list" : input.substring("/memory ".length()).trim();
    String toolName;
    ObjectNode json = MAPPER.createObjectNode();
    if (rest.equals("list") || rest.startsWith("list ")) {
      toolName = "list_memory";
      String query = rest.length() > 4 ? rest.substring(4).trim() : "";
      if (!query.isBlank()) json.put("query", query);
    } else if (rest.startsWith("add ")) {
      toolName = "save_memory";
      String[] parts = splitPayload(rest.substring("add ".length()).trim(), 3);
      if (parts.length < 3) return "Usage: /memory add <type>::<title>::<content>";
      json.put("type", parts[0]);
      json.put("title", parts[1]);
      json.put("content", parts[2]);
    } else if (rest.startsWith("delete ")) {
      toolName = "delete_memory";
      json.put("id", rest.substring("delete ".length()).trim());
    } else {
      return "Usage: /memory list [query] | /memory add <type>::<title>::<content> | /memory delete <id>";
    }
    return tools.execute(toolName, json, context).output();
  }

  public static String worktreesText(Path cwd) {
    GitWorktreeService worktreeService = new GitWorktreeService(cwd);
    if (!worktreeService.available()) {
      return "Current workspace is not a Git repository.";
    }
    var items = worktreeService.list();
    if (items.isEmpty()) return "(no worktrees)";
    StringBuilder out = new StringBuilder();
    for (var item : items) {
      out.append(item.current() ? "* " : "  ")
          .append(item.branch() == null ? "(detached)" : item.branch())
          .append("  ").append(item.path())
          .append("  ").append(item.changedFiles()).append(" changed")
          .append("\n");
    }
    return out.toString().trim();
  }

  public static String[] splitPayload(String payload, int limit) {
    String[] parts = limit > 0 ? payload.split("::", limit) : payload.split("::", -1);
    for (int i = 0; i < parts.length; i++) parts[i] = parts[i].trim();
    return parts;
  }

  private static String formatTodos(TodoStore store, boolean activeOnly) {
    var groups = activeOnly ? store.recentActiveGroups() : store.groups();
    if (groups.isEmpty()) return "(no todos)";
    StringBuilder out = new StringBuilder();
    int pending = 0, inProgress = 0, completed = 0;
    for (var group : groups) {
      out.append(group.title())
          .append(" [groupId=").append(group.id()).append("] ")
          .append(group.hasActiveItems() ? "active" : "completed")
          .append(" (")
          .append(group.inProgressCount()).append(" in progress, ")
          .append(group.pendingCount()).append(" pending, ")
          .append(group.completedCount()).append(" completed)")
          .append("\n");
      for (var todo : group.entries()) {
        String icon = switch (todo.status()) {
          case "completed" -> {
            completed++;
            yield "[x]";
          }
          case "in_progress" -> {
            inProgress++;
            yield "[>]";
          }
          default -> {
            pending++;
            yield "[ ]";
          }
        };
        out.append("  ").append(icon).append(" ").append(todo.id()).append(": ").append(todo.content()).append("\n");
      }
    }
    out.append("--- ").append(groups.size()).append(" group(s), ")
        .append(pending + inProgress + completed).append(" todo(s) (")
        .append(pending).append(" pending, ")
        .append(inProgress).append(" in progress, ")
        .append(completed).append(" completed)");
    return out.toString().trim();
  }
}
