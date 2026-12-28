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
    return build(services, catalog, null, false);
  }

  /** 生产工具表。传入探索工具时才注册 {@code explore}，并同时注册三个查询工具。旧测试工厂保持第三期工具集。 */
  public static ToolRegistry create(WorkspaceServices services, SessionMcpCatalog catalog, ExploreTool explore) {
    return build(services, catalog, explore, true);
  }

  /** 对外 MCP 工具表。含三个只读查询工具，不含探索和交付工具。 */
  public static ToolRegistry createMcp(WorkspaceServices services) {
    return createMcp(services, null);
  }

  /** 引导工具表也可带上会话 MCP 目录，供模型适配器列出辅助工具。 */
  public static ToolRegistry createMcp(WorkspaceServices services, SessionMcpCatalog catalog) {
    return build(services, catalog, null, true);
  }

  private static ToolRegistry build(
      WorkspaceServices services,
      SessionMcpCatalog catalog,
      ExploreTool explore,
      boolean queryTools
  ) {
    WorkspaceServices resolved = services == null ? WorkspaceServices.createDefault() : services;
    List<ToolDefinition> tools = new java.util.ArrayList<>(List.of(
        new ListFilesTool(),
        new GrepFilesTool(),
        new GlobFilesTool(),
        new ReadFileTool()));
    if (queryTools) {
      var index = resolved.symbolIndexService();
      tools.add(new SymbolQueryTool(SymbolQueryTool.Kind.DEFINITION, index));
      tools.add(new SymbolQueryTool(SymbolQueryTool.Kind.REFERENCES, index));
      tools.add(new SymbolQueryTool(SymbolQueryTool.Kind.IMPLEMENTATIONS, index));
    }
    tools.addAll(List.of(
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
