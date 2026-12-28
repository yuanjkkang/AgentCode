package com.agentcode.tools;

import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolRegistry;
import java.util.List;

/** 内置工具集工厂。MCP 动态工具由会话目录按执行工作区提供，不进入该注册表。 */
public final class DefaultTools {
  private DefaultTools() {
  }

  public static ToolRegistry create() {
    return create(WorkspaceServices.createDefault());
  }

  public static ToolRegistry create(WorkspaceServices services) {
    return create(services, null);
  }

  public static ToolRegistry create(WorkspaceServices services, SessionMcpCatalog catalog) {
    return create(services, catalog, null);
  }

  /** 生产工具表。传入探索工具时才注册 {@code explore}，旧测试工厂保持第三期工具集。 */
  public static ToolRegistry create(WorkspaceServices services, SessionMcpCatalog catalog, ExploreTool explore) {
    WorkspaceServices resolved = services == null ? WorkspaceServices.createDefault() : services;
    List<ToolDefinition> tools = new java.util.ArrayList<>(List.of(
        new ListFilesTool(),
        new GrepFilesTool(),
        new GlobFilesTool(),
        new ReadFileTool(),
        new WriteFileTool(),
        new RunCommandTool(resolved.commandSandbox()),
        new BackgroundTasksTool(resolved.commandSandbox()),
        new EditFileTool(),
        new PatchFileTool(),
        new ModifyFileTool(),
        new AskUserTool(),
        new WebFetchTool(),
        new WebSearchTool(),
        new LoadSkillTool(LoadSkillTool.Kind.LIST),
        new LoadSkillTool(LoadSkillTool.Kind.LOAD),
        new MemoryTool(MemoryTool.Kind.SAVE),
        new MemoryTool(MemoryTool.Kind.LIST),
        new MemoryTool(MemoryTool.Kind.DELETE),
        new TodoTool(TodoTool.Kind.CREATE),
        new TodoTool(TodoTool.Kind.UPDATE),
        new TodoTool(TodoTool.Kind.LIST),
        new McpHelperTool(McpHelperTool.Kind.LIST_RESOURCES, catalog),
        new McpHelperTool(McpHelperTool.Kind.READ_RESOURCE, catalog),
        new McpHelperTool(McpHelperTool.Kind.LIST_PROMPTS, catalog),
        new McpHelperTool(McpHelperTool.Kind.GET_PROMPT, catalog),
        new UndoTool(UndoTool.Kind.UNDO),
        new UndoTool(UndoTool.Kind.UNDO_LIST),
        new UndoTool(UndoTool.Kind.UNDO_ALL),
        new CheckpointTool(CheckpointTool.Kind.LIST, resolved.checkpointService()),
        new CheckpointTool(CheckpointTool.Kind.RESTORE, resolved.checkpointService()),
        new GitStatusTool(resolved.gitQueryService()),
        new GitDiffTool(resolved.gitQueryService()),
        new GitLogTool(resolved.gitQueryService()),
        new PresentPlanTool()));
    if (explore != null) {
      tools.add(new RecordDeliveryReviewTool());
      tools.add(new PresentDeliveryDocTool());
      tools.add(explore);
    }
    return new ToolRegistry(tools);
  }
}
