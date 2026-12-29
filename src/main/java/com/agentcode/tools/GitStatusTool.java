package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.agentcode.git.GitChangedFile;
import com.agentcode.git.GitQueryService;
import com.agentcode.git.GitStatusSnapshot;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

/** 只读查看当前分支和变更文件。非仓库时返回说明，不把本轮打成失败。 */
public class GitStatusTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return true;
  }

  private final GitQueryService queryService;

  public GitStatusTool() {
    this(new GitQueryService());
  }

  public GitStatusTool(GitQueryService queryService) {
    this.queryService = queryService == null ? new GitQueryService() : queryService;
  }

  @Override public String name() { return "git_status"; }
  @Override public String description() {
    return "Show the current Git branch and changed files. Read-only.";
  }
  @Override public JsonNode inputSchema() { return JsonSchemas.schema(); }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    if (!queryService.isGitRepository(context.cwd())) {
      return ToolResult.ok("Not a git repository.");
    }
    var rules = GitQueryService.rulesFor(context.cwd());
    if (rules.enabled() && !rules.snapshot().valid()) {
      return ToolResult.error(rules.invalidMessage());
    }
    GitStatusSnapshot snapshot = queryService.readStatus(context.cwd());
    StringBuilder out = new StringBuilder();
    out.append("branch: ").append(snapshot.branch()).append('\n');
    out.append("detached: ").append(snapshot.detached()).append('\n');
    int limit = Math.min(snapshot.files().size(), GitQueryService.MAX_STATUS_FILES);
    for (int i = 0; i < limit; i++) {
      GitChangedFile file = snapshot.files().get(i);
      out.append(file.status()).append('\t').append(file.path()).append('\n');
    }
    if (snapshot.files().size() > GitQueryService.MAX_STATUS_FILES) {
      out.append("[truncated: showing ").append(GitQueryService.MAX_STATUS_FILES)
          .append(" of ").append(snapshot.files().size()).append(" files]");
    }
    return ToolResult.ok(out.toString().stripTrailing());
  }
}
