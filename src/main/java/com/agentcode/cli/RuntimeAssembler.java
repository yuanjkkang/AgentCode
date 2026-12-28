package com.agentcode.cli;

import com.agentcode.config.ConfigLoader;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.context.ProjectMapService;
import com.agentcode.context.RepoMapService;
import com.agentcode.fs.PathRuleService;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.model.ModelAdapter;
import com.agentcode.model.ModelAdapterFactory;
import com.agentcode.model.ModelRole;
import com.agentcode.model.RoleModelRegistry;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolRegistry;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.WorkspaceServices;
import java.nio.file.Path;

/**
 * 为 CLI、TUI、Web 装配共用运行时：配置、工具、MCP、模型和权限。
 *
 * <p>调用方拿到 {@link AssembledRuntime} 后，若要保持相同默认行为，
 * 不应再各自构造这些协作对象。
 */
final class RuntimeAssembler {
  private RuntimeAssembler() {
  }

  record AssembledRuntime(
      Path cwd,
      RuntimeConfig config,
      PermissionManager permissions,
      ToolRegistry tools,
      ModelAdapter model,
      GitCheckpointService checkpointService,
      PathRuleService pathRuleService,
      com.agentcode.sandbox.CommandSandbox commandSandbox,
      SystemPromptAssembler promptAssembler,
      RepoMapService repoMapService,
      SessionMcpCatalog mcpCatalog,
      RoleModelRegistry roleModels,
      ProjectMapService projectMapService,
      com.agentcode.context.SymbolIndexService symbolIndexService
  ) {
  }

  static AssembledRuntime assemble(Path cwd, ConfigLoader.CliOverrides overrides, boolean mock) {
    RuntimeConfig config = ConfigLoader.applyCliOverrides(new ConfigLoader().load(cwd), overrides);
    WorkspaceServices services = WorkspaceServices.createDefault(cwd);
    SessionMcpCatalog mcpCatalog = new SessionMcpCatalog();
    // 先建含查询工具、不含 explore 的引导表，再把同一份表交给探索子循环。
    ToolRegistry bootstrapTools = DefaultTools.createMcp(services, mcpCatalog);
    ModelAdapter model = ModelAdapterFactory.create(config, bootstrapTools, mock);
    RoleModelRegistry roleModels = new RoleModelRegistry(config, bootstrapTools, mock, model);
    ModelAdapter exploreModel = roleModels.adapterFor(ModelRole.EXPLORE);
    var explore = new com.agentcode.tools.ExploreTool(new com.agentcode.subagent.SubagentRunner(
        exploreModel, 128, com.agentcode.subagent.SubagentRunner.subagentTools(bootstrapTools)));
    ToolRegistry tools = DefaultTools.create(services, mcpCatalog, explore);
    RepoMapService repoMapService = services.repoMapService();
    ProjectMapService projectMapService = new ProjectMapService(repoMapService);
    SystemPromptAssembler promptAssembler = new SystemPromptAssembler(repoMapService);
    return new AssembledRuntime(
        cwd, config,
        new PermissionManager(cwd, new com.agentcode.permissions.PermissionStore(),
            new com.agentcode.permissions.ConsolePermissionPrompt(), null, null, null,
            services.commandSandbox(), true),
        tools, model, services.checkpointService(),
        services.pathRuleService(), services.commandSandbox(), promptAssembler, repoMapService,
        mcpCatalog, roleModels, projectMapService, services.symbolIndexService());
  }
}
