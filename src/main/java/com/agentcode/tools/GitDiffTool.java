package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.git.GitQueryService;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;
import java.nio.file.Path;

/** 只读查看未暂存或已暂存 Diff。输出超过 400 行时截断。 */
public class GitDiffTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return true;
  }

  private final GitQueryService queryService;

  public GitDiffTool() {
    this(new GitQueryService());
  }

  public GitDiffTool(GitQueryService queryService) {
    this.queryService = queryService == null ? new GitQueryService() : queryService;
  }

  @Override public String name() { return "git_diff"; }
  @Override public String description() {
    return "Show unstaged Git diff by default. Set staged=true for staged changes. Read-only.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("path", JsonSchemas.stringProp("Optional file path to narrow the diff"));
    props.set("staged", JsonSchemas.booleanProp("When true, show staged diff"));
    return schema;
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    if (!queryService.isGitRepository(context.cwd())) {
      return ToolResult.ok("Not a git repository.");
    }
    var rules = GitQueryService.rulesFor(context.cwd());
    if (rules.enabled() && !rules.snapshot().valid()) {
      return ToolResult.error(rules.invalidMessage());
    }
    String relativePath = JsonSchemas.text(input, "path", "");
    if (!relativePath.isBlank() && escapesWorkspace(context.cwd(), relativePath)) {
      return ToolResult.error("Path is not allowed: " + relativePath);
    }
    boolean staged = JsonSchemas.bool(input, "staged", false);
    String diff = queryService.readDiff(context.cwd(), relativePath, staged);
    return ToolResult.ok(truncate(diff));
  }

  private static boolean escapesWorkspace(Path cwd, String relativePath) {
    Path root = CanonicalPath.resolve(cwd);
    Path resolved = CanonicalPath.resolve(cwd.resolve(relativePath));
    return !resolved.startsWith(root);
  }

  private static String truncate(String diff) {
    if (diff == null || diff.isBlank()) return "";
    String[] lines = diff.replace("\r", "").split("\n", -1);
    if (lines.length <= GitQueryService.MAX_DIFF_LINES) return diff.stripTrailing();
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < GitQueryService.MAX_DIFF_LINES; i++) {
      if (i > 0) out.append('\n');
      out.append(lines[i]);
    }
    out.append("\n[truncated: showing ").append(GitQueryService.MAX_DIFF_LINES)
        .append(" of ").append(lines.length)
        .append(" lines. Narrow to a single file.]");
    return out.toString();
  }
}
