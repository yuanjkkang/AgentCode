package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.git.GitCommitSummary;
import com.agentcode.git.GitQueryService;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

/** 只读查看最近提交摘要。默认 20 条，最多 50 条。 */
public class GitLogTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return true;
  }

  private final GitQueryService queryService;

  public GitLogTool() {
    this(new GitQueryService());
  }

  public GitLogTool(GitQueryService queryService) {
    this.queryService = queryService == null ? new GitQueryService() : queryService;
  }

  @Override public String name() { return "git_log"; }
  @Override public String description() {
    return "Show recent Git commits with short hash, author, time, and title. Read-only.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("maxCount", JsonSchemas.integerProp("Maximum commits to return (default: 20, max: 50)"));
    return schema;
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    if (!queryService.isGitRepository(context.cwd())) {
      return ToolResult.ok("Not a git repository.");
    }
    int maxCount = JsonSchemas.integerAny(input, GitQueryService.DEFAULT_LOG_COUNT, "maxCount", "max_count");
    StringBuilder out = new StringBuilder();
    for (GitCommitSummary commit : queryService.readRecentCommits(context.cwd(), maxCount)) {
      if (!out.isEmpty()) out.append('\n');
      out.append(commit.shortHash()).append(' ')
          .append(commit.author()).append(' ')
          .append(commit.time()).append(' ')
          .append(commit.title());
    }
    return ToolResult.ok(out.toString());
  }
}
