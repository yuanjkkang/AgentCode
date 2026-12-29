package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 按 glob 模式列出工作区内可读路径。目录结果带 {@code /} 后缀。 */
public class GlobFilesTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return WorkspaceFileAccess.canReadInParallel(context, input);
  }

  private static final int DEFAULT_MAX_RESULTS = 200;

  @Override public String name() { return "glob_files"; }
  @Override public String description() { return "Find files by glob pattern, for example **/*Test.java."; }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("pattern", JsonSchemas.stringProp("Glob pattern, for example **/*Test.java"));
    props.set("path", JsonSchemas.stringProp("Directory to search in (default: workspace root)"));
    props.set("maxResults", JsonSchemas.integerProp("Maximum paths to return (default: 200)"));
    return JsonSchemas.required(schema, "pattern");
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) throws Exception {
    String pattern = JsonSchemas.text(input, "pattern", "");
    if (pattern.isBlank()) return ToolResult.error("pattern is required");
    WorkspaceFileAccess.ResolvedPath resolved = WorkspaceFileAccess.resolveReadable(
        context, JsonSchemas.text(input, "path", "."));
    if (!resolved.ok()) return ToolResult.error(resolved.error());
    Path root = resolved.path();
    if (!Files.isDirectory(root)) return ToolResult.error("Not a directory: " + root);
    int maxResults = JsonSchemas.integerAny(input, DEFAULT_MAX_RESULTS, "maxResults", "max_results");
    if (maxResults < 1) return ToolResult.error("maxResults must be >= 1");

    List<String> matches = new ArrayList<>();
    boolean truncated = false;
    int skipped = 0;
    var rules = WorkspaceFileAccess.pathRules(context);
    try (var paths = Files.walk(root, WorkspaceFileAccess.MAX_WALK_DEPTH)) {
      for (Path candidate : paths.filter(path -> !path.equals(root)).sorted().toList()) {
        if (rules.shouldSkip(context.cwd(), candidate)) {
          if (rules.countsAsProtectedSkip(context.cwd(), candidate)) skipped++;
          continue;
        }
        if (!WorkspaceFileAccess.matchesGlob(root, candidate, pattern)
            || !context.permissions().canRead(candidate)) {
          continue;
        }
        String relative = root.relativize(candidate).toString().replace('\\', '/');
        if (Files.isDirectory(candidate) && !relative.endsWith("/")) relative = relative + "/";
        matches.add(relative);
        if (matches.size() >= maxResults) {
          truncated = true;
          break;
        }
      }
    }
    String skip = com.agentcode.fs.PathRuleService.skipSummary(skipped);
    if (matches.isEmpty()) {
      String path = JsonSchemas.text(input, "path", ".");
      String output = "没有匹配。pattern=" + pattern + " path=" + path;
      if (!skip.isBlank()) output = output + "\n" + skip;
      return ToolResult.ok(output);
    }
    String output = String.join("\n", matches);
    if (truncated) {
      output = output + (output.isBlank() ? "" : "\n") + "[truncated: maxResults=" + maxResults + "]";
    }
    if (!skip.isBlank()) output = output + (output.isBlank() ? "" : "\n") + skip;
    return ToolResult.ok(output);
  }
}
