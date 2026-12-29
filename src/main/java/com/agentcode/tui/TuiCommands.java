package com.agentcode.tui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.command.ModeCommands;
import com.agentcode.command.SlashCommand;
import com.agentcode.command.SlashCommandCatalog;
import com.agentcode.command.SlashCommandHandlers;
import com.agentcode.skills.SkillService;
import com.agentcode.tools.WorkspaceFileAccess;
import java.nio.file.Path;
import java.util.List;

/**
 * 分发斜杠命令和本地工具快捷方式。
 * 通过包内可见方法回调 {@link TuiApp}。
 *
 * <p>补全菜单和 {@code /help} 文本来自 {@link SlashCommandCatalog}。
 * todo、memory、worktree 等共用处理来自 {@link SlashCommandHandlers}。
 * 本类负责把结果写入 TUI 会话记录。
 */
final class TuiCommands {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private TuiCommands() {}

  static final List<SlashCommand> SLASH_COMMANDS = SlashCommandCatalog.tuiMenuCommands();

  /**
   * 执行斜杠命令或本地快捷方式。
   * 返回 true 表示命令已处理，调用方应重新渲染；
   * 返回 false 表示这段文本应提交给模型。
   */
  static boolean execute(String text, TuiApp app) {
    if (text.equals("/exit")) {
      app.setRunning(false);
      return true;
    }
    if (text.equals("/help")) { app.addEntry(assistant(app.nextEntryId(), helpText())); return true; }
    if (text.equals("/experience")) { app.addEntry(assistant(app.nextEntryId(), app.experienceView())); return true; }
    if (text.equals("/tools")) { app.addEntry(assistant(app.nextEntryId(), toolsText(app))); return true; }
    if (text.equals("/skills")) { app.addEntry(assistant(app.nextEntryId(), skillsText(app))); return true; }
    if (text.equals("/sessions")) { app.addEntry(assistant(app.nextEntryId(), sessionsText(app))); return true; }
    if (text.equals("/status")) { app.addEntry(assistant(app.nextEntryId(), statusText(app))); return true; }
    if (text.equals("/roles")) { app.addEntry(assistant(app.nextEntryId(), app.roleModels().rolesSummary())); return true; }
    if (text.equals("/deliver")) { app.addEntry(assistant(app.nextEntryId(), "请给出本次交付目标。用法：/deliver <目标>")); return true; }
    if (text.equals("/deliver stop") || text.startsWith("/deliver ")) { return false; }
    if (text.equals("/worktrees")) { app.addEntry(assistant(app.nextEntryId(), worktreesText(app))); return true; }
    if (text.startsWith("/mcp")) { handleMcp(text, app); return true; }
    if (text.equals("/model")) { app.addEntry(assistant(app.nextEntryId(), app.modelName())); return true; }
    if (text.startsWith("/model ")) { app.switchModel(text.substring("/model ".length()).trim()); return true; }
    if (text.equals("/protocol") || text.startsWith("/protocol ")) { app.switchProtocol(text); return true; }
    if (com.agentcode.command.EffortCommands.isEffortCommand(text)) { app.switchProtocol(text); return true; }
    if (tryLocalShortcut(text, app)) return true;
    if (text.equals("/memory") || text.startsWith("/memory ")) {
      app.addEntry(assistant(app.nextEntryId(), SlashCommandHandlers.runMemory(
          text, app.tools(), app.toolContext()))); return true;
    }
    if (text.equals("/todo") || text.startsWith("/todo ")) {
      app.addEntry(assistant(app.nextEntryId(), SlashCommandHandlers.runTodo(text, app.cwd()))); return true;
    }
    if (text.equals("/new")) { app.newSession(); return true; }
    if (text.equals("/fork")) { app.forkSession(); return true; }
    if (text.startsWith("/resume")) { handleResume(text, app); return true; }
    if (text.startsWith("/rename ")) { app.renameSession(text.substring("/rename ".length()).trim()); return true; }
    if (text.equals("/compact")) { app.runCompact(); return true; }
    if (text.equals("/progress")) { app.toggleProgressDetails(); return true; }
    if (text.equals("/config-paths")) { app.addEntry(assistant(app.nextEntryId(), configPathsText())); return true; }
    if (text.equals("/permissions")) { app.addEntry(assistant(app.nextEntryId(), app.permissionsSummary()
        + "\nmode=" + app.modeLabel())); return true; }
    if (ModeCommands.isModeCommand(text)) { app.applyModeCommand(text); return true; }
    return false;
  }

  // --- 纯命令处理 ---

  private static String helpText() {
    return SlashCommandCatalog.tuiHelpText();
  }

  private static String toolsText(TuiApp app) {
    var sb = new StringBuilder();
    for (var t : app.tools().list()) {
      sb.append(t.name()).append(": ").append(t.description()).append("\n");
    }
    if (app.mcpCatalog() != null) {
      for (var t : app.mcpCatalog().toolsFor(app.cwd())) {
        sb.append(t.name()).append(": ").append(t.description()).append("\n");
      }
    }
    return sb.toString().trim();
  }

  private static String skillsText(TuiApp app) {
    var skills = new SkillService(app.cwd()).discover();
    if (skills.isEmpty()) return "(none)";
    var sb = new StringBuilder();
    skills.forEach(s -> sb.append(s.name()).append(": ").append(s.skillFile()).append("\n"));
    return sb.toString().trim();
  }

  private static String sessionsText(TuiApp app) {
    try {
      var summaries = app.sessions().list();
      if (summaries.isEmpty()) return "(none)";
      var sb = new StringBuilder();
      summaries.forEach(s ->
          sb.append(s.id()).append("  ").append(s.title()).append("  ").append(s.updatedAt()).append("\n"));
      return sb.toString().trim();
    } catch (Throwable e) {
      return "Error: " + e.getMessage();
    }
  }

  private static String statusText(TuiApp app) {
    var stats = app.contextStats();
    return "workspace=" + app.cwd()
        + "\nsession=" + app.sessionId()
        + "\nmode=" + app.modeLabel()
        + "\nmodel=" + app.modelName()
        + "\nprotocol=" + app.protocolName()
        + "\neffort=" + app.effortName()
        + "\nsandbox=" + app.sandboxLabel()
        + "\ntools=" + app.toolCount()
        + "\nskills=" + (app.skillCount() >= 0 ? app.skillCount() : "?")
        + "\nmcp=" + (app.mcpToolCount() >= 0 ? app.mcpToolCount() : "?")
        + "\nctx=" + (stats != null ? stats.estimatedTokens() + " est tokens, level=" + stats.warningLevel() : "?")
        + deliveryStatus(app)
        + app.recentMetrics();
  }

  private static String deliveryStatus(TuiApp app) {
    var delivery = app.delivery();
    if (delivery == null) return "";
    var snapshot = delivery.snapshot();
    if (!snapshot.active() && !snapshot.awaitingPathChoice()) return "";
    return "\ndelivery=" + snapshot.taskShortName() + "/" + snapshot.stage().label()
        + "/" + snapshot.docStatus().label();
  }

  private static String worktreesText(TuiApp app) {
    return SlashCommandHandlers.worktreesText(app.cwd());
  }

  private static void handleMcp(String text, TuiApp app) {
    if (!text.equals("/mcp")) {
      app.addEntry(assistant(app.nextEntryId(), "Usage: /mcp"));
    } else {
      app.addEntry(assistant(app.nextEntryId(), app.mcpStatus()));
    }
  }

  private static void handleResume(String text, TuiApp app) {
    if (text.equals("/resume")) {
      app.openSessionPicker();
    } else {
      app.resumeSessionById(text.substring("/resume ".length()).trim());
    }
  }

  private static String configPathsText() {
    return "home=" + com.agentcode.config.RuntimeConfig.homeDir();
  }

  // --- 本地工具快捷方式 ---

  static boolean tryLocalShortcut(String text, TuiApp app) {
    ObjectNode input = MAPPER.createObjectNode();
    String toolName = null;
    if (text.equals("/ls") || text.startsWith("/ls ")) {
      toolName = "list_files";
      String path = text.length() > 3 ? text.substring(3).trim() : ".";
      input.put("path", path.isBlank() ? "." : path);
    } else if (text.startsWith("/read ")) {
      toolName = "read_file";
      input.put("path", text.substring("/read ".length()).trim());
    } else if (text.startsWith("/grep ")) {
      toolName = "grep_files";
      String[] parts = SlashCommandHandlers.splitPayload(text.substring("/grep ".length()).trim(), 2);
      input.put("pattern", parts[0]);
      input.put("path", parts.length > 1 && !parts[1].isBlank() ? parts[1] : ".");
    } else if (text.startsWith("/write ")) {
      toolName = "write_file";
      String[] parts = SlashCommandHandlers.splitPayload(text.substring("/write ".length()).trim(), 2);
      if (parts.length < 2) { app.addEntry(assistant(app.nextEntryId(), "Usage: /write <path>::<content>")); return true; }
      input.put("path", parts[0]);
      input.put("content", parts[1]);
    } else if (text.startsWith("/modify ")) {
      toolName = "modify_file";
      String[] parts = SlashCommandHandlers.splitPayload(text.substring("/modify ".length()).trim(), 2);
      if (parts.length < 2) { app.addEntry(assistant(app.nextEntryId(), "Usage: /modify <path>::<content>")); return true; }
      input.put("path", parts[0]);
      input.put("content", parts[1]);
    } else if (text.startsWith("/edit ")) {
      toolName = "edit_file";
      String[] parts = SlashCommandHandlers.splitPayload(text.substring("/edit ".length()).trim(), 3);
      if (parts.length < 3) { app.addEntry(assistant(app.nextEntryId(), "Usage: /edit <path>::<search>::<replace>")); return true; }
      input.put("path", parts[0]);
      input.put("oldText", parts[1]);
      input.put("newText", parts[2]);
    } else if (text.startsWith("/patch ")) {
      return runPatchShortcut(text.substring("/patch ".length()).trim(), app);
    } else if (text.startsWith("/cmd ")) {
      toolName = "run_command";
      input.put("command", parseCmdShortcut(text.substring("/cmd ".length()).trim(), app.cwd()));
    }
    if (toolName == null) return false;
    app.runShortcutTool(toolName, input);
    return true;
  }

  private static boolean runPatchShortcut(String payload, TuiApp app) {
    String[] parts = SlashCommandHandlers.splitPayload(payload, 0);
    if (parts.length < 3 || parts.length % 2 == 0) {
      app.addEntry(assistant(app.nextEntryId(), "Usage: /patch <path>::<search>::<replace>[::<search>::<replace>...]"));
      return true;
    }
    try {
      String before;
      try {
        before = WorkspaceFileAccess.readRaw(
            app.toolContext(), parts[0]);
      } catch (Exception readError) {
        app.addEntry(new TranscriptEntry.Tool(app.nextEntryId(), "patch",
            TranscriptEntry.ToolStatus.ERROR, readError.getMessage()));
        return true;
      }
      String after = before;
      for (int i = 1; i < parts.length; i += 2) {
        after = after.replace(parts[i], parts[i + 1]);
      }
      ObjectNode input = MAPPER.createObjectNode()
          .put("path", parts[0])
          .put("content", after);
      app.runShortcutTool("modify_file", input);
    } catch (Exception error) {
      app.addEntry(new TranscriptEntry.Tool(app.nextEntryId(), "patch",
          TranscriptEntry.ToolStatus.ERROR, error.getMessage()));
    }
    return true;
  }

  // --- 辅助方法 ---

  private static TranscriptEntry assistant(int id, String body) {
    return new TranscriptEntry.Assistant(id, body);
  }

  private static String parseCmdShortcut(String payload, Path cwd) {
    String[] parts = SlashCommandHandlers.splitPayload(payload, 2);
    if (parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()) {
      try {
        if (java.nio.file.Files.isDirectory(cwd.resolve(parts[0]).normalize())) {
          return parts[1].isBlank() ? parts[0] : parts[1];
        }
      } catch (Exception ignored) {
      }
    }
    return payload;
  }
}
