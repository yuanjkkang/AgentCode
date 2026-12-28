package com.agentcode.tools;

import com.agentcode.context.RepoMapService;
import com.agentcode.context.SymbolIndexService;
import com.agentcode.fs.PathRuleService;
import com.agentcode.git.GitCheckpointService;
import com.agentcode.git.GitQueryService;
import com.agentcode.sandbox.CommandSandbox;
import java.nio.file.Path;

/**
 * 同一工作区共用的领域服务装配。
 *
 * <p>检查点、只读 Git 查询和符号情报都从这里取出，避免三端各自创建。
 */
public final class WorkspaceServices {
  private final GitCheckpointService checkpointService;
  private final GitQueryService gitQueryService;
  private final PathRuleService pathRuleService;
  private final CommandSandbox commandSandbox;
  private final RepoMapService repoMapService;
  private final SymbolIndexService symbolIndexService;

  private WorkspaceServices(GitCheckpointService checkpointService, GitQueryService gitQueryService,
      PathRuleService pathRuleService, CommandSandbox commandSandbox, RepoMapService repoMapService,
      SymbolIndexService symbolIndexService) {
    this.checkpointService = checkpointService;
    this.gitQueryService = gitQueryService;
    this.pathRuleService = pathRuleService;
    this.commandSandbox = commandSandbox == null ? CommandSandbox.systemDefault() : commandSandbox;
    this.repoMapService = repoMapService == null ? new RepoMapService() : repoMapService;
    this.symbolIndexService = symbolIndexService == null ? new SymbolIndexService() : symbolIndexService;
  }

  public static WorkspaceServices createDefault() {
    return new WorkspaceServices(new GitCheckpointService(), new GitQueryService(), null,
        CommandSandbox.systemDefault(), new RepoMapService(), new SymbolIndexService());
  }

  public static WorkspaceServices createDefault(Path workspaceRoot) {
    return new WorkspaceServices(new GitCheckpointService(), new GitQueryService(),
        workspaceRoot == null ? null : PathRuleService.defaultFor(workspaceRoot),
        CommandSandbox.systemDefault(), new RepoMapService(), new SymbolIndexService());
  }

  public GitCheckpointService checkpointService() {
    return checkpointService;
  }

  public GitQueryService gitQueryService() {
    return gitQueryService;
  }

  public PathRuleService pathRuleService() {
    return pathRuleService;
  }

  public CommandSandbox commandSandbox() {
    return commandSandbox;
  }

  public RepoMapService repoMapService() {
    return repoMapService;
  }

  public SymbolIndexService symbolIndexService() {
    return symbolIndexService;
  }
}
