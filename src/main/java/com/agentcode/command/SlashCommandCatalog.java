package com.agentcode.command;

import java.util.ArrayList;
import java.util.List;

/**
 * 斜杠命令用法和帮助文本的唯一来源。
 *
 * <p>共享命令同时出现在 CLI 和 TUI。某一端独有的命令也登记在这里，
 * 新增命令时改目录并补处理器，不再复制一份帮助文案。
 */
public final class SlashCommandCatalog {
  private static final List<SlashCommand> SHARED = List.of(
      command("/help", "Show commands"),
      command("/tools", "List available tools"),
      command("/skills", "List discovered skills"),
      command("/sessions", "List saved sessions"),
      command("/status", "Show workspace, session, and context stats"),
      command("/worktrees", "List Git worktrees for this repository"),
      command("/model", "Show or switch active model"),
      command("/protocol", "Show or switch model protocol"),
      command("/effort", "Show or switch reasoning effort"),
      command("/mcp", "Show MCP server and tool status"),
      command("/memory", "List, add, or delete persistent memories"),
      command("/experience", "Show the last completed turn experience chain"),
      command("/todo", "List grouped todo tasks, or add, update, or delete them"),
      command("/new", "Start a new session"),
      command("/resume", "Load a saved session"),
      command("/fork", "Save current transcript into a new session"),
      command("/rename <name>", "Rename current session metadata"),
      command("/compact", "Compact middle conversation messages"),
      command("/config-paths", "Show config home directory"),
      command("/permissions", "Show permission storage and rule counts"),
      command("/mode", "Show or switch the current session mode"),
      command("/roles", "Show explore, design, implement, and review models"),
      command("/deliver <goal>", "Enter the delivery path with a goal"),
      command("/deliver stop", "Leave the delivery path"),
      command("/plan", "Enter plan mode"),
      command("/act", "Leave plan mode after the confirm UI is closed"),
      command("/exit", "Exit")
  );

  private static final List<SlashCommand> CLI_ONLY = List.of(
      command("/projects", "List projects with saved sessions"),
      command("/resume <id>", "Load a saved session by id"),
      command("/todo active", "List recent unfinished todo groups"),
      command("/model <name>", "Switch model and persist to user settings"),
      command("/protocol <name>", "Switch protocol: anthropic, openai, or mock")
  );

  private static final List<SlashCommand> TUI_MENU_ONLY = List.of(
      command("/ls [path]", "List local files without model call"),
      command("/grep <pattern>::[path]", "Search local files without model call"),
      command("/read <path>", "Read local file without model call"),
      command("/write <path>::<content>", "Write local file with review"),
      command("/modify <path>::<content>", "Replace local file with review"),
      command("/edit <path>::<search>::<replace>", "Edit local file with review"),
      command("/patch <path>::<search>::<replace>...", "Batch replace local file with review"),
      command("/cmd <command>", "Run local command without model call"),
      command("/progress", "Toggle detailed progress view")
  );

  private static final List<SlashCommand> TUI_HELP_EXTRAS = List.of(
      command("/model <name>", "Switch model and persist to user settings"),
      command("/protocol <name>", "Switch protocol: anthropic, openai, or mock"),
      command("/memory list [query]", "List persistent memories"),
      command("/memory add <type>::<title>::<content>", "Save a memory"),
      command("/memory delete <id>", "Delete a memory"),
      command("/todo active", "List recent unfinished task groups"),
      command("/resume <id>", "Load a saved session by id")
  );

  private SlashCommandCatalog() {
  }

  /** CLI 与 TUI 必须使用同一套说明的共享命令。 */
  public static List<SlashCommand> sharedCommands() {
    return SHARED;
  }

  /** 行式 CLI 的帮助条目。 */
  public static List<SlashCommand> cliHelpCommands() {
    List<SlashCommand> commands = new ArrayList<>(SHARED);
    commands.addAll(CLI_ONLY);
    return List.copyOf(commands);
  }

  /** TUI 斜杠补全菜单中的命令。 */
  public static List<SlashCommand> tuiMenuCommands() {
    List<SlashCommand> commands = new ArrayList<>(SHARED);
    commands.addAll(TUI_MENU_ONLY);
    return List.copyOf(commands);
  }

  /** TUI {@code /help} 会话记录中的帮助条目。 */
  public static List<SlashCommand> tuiHelpCommands() {
    List<SlashCommand> commands = new ArrayList<>(tuiMenuCommands());
    commands.addAll(TUI_HELP_EXTRAS);
    return List.copyOf(commands);
  }

  public static String cliHelpText() {
    return formatHelp(cliHelpCommands());
  }

  public static String tuiHelpText() {
    return formatHelp(tuiHelpCommands());
  }

  static String formatHelp(List<SlashCommand> commands) {
    int width = commands.stream().mapToInt(command -> command.usage().length()).max().orElse(0);
    StringBuilder text = new StringBuilder();
    for (SlashCommand command : commands) {
      if (!text.isEmpty()) text.append('\n');
      text.append(command.usage());
      text.append(" ".repeat(Math.max(1, width - command.usage().length() + 2)));
      text.append(command.description());
    }
    return text.toString();
  }

  private static SlashCommand command(String usage, String description) {
    return new SlashCommand(usage, description);
  }
}
