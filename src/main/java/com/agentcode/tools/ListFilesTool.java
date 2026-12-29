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

public class ListFilesTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return WorkspaceFileAccess.canReadInParallel(context, input);
  }

  @Override public String name() { return "list_files"; }
  @Override public String description() { return "List files in a directory."; }
  @Override
  public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("path", JsonSchemas.stringProp("Directory path (default: workspace root)"));
    return schema;
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) throws Exception {
    WorkspaceFileAccess.ResolvedPath resolved = WorkspaceFileAccess.resolveReadable(
        context, JsonSchemas.text(input, "path", "."));
    if (!resolved.ok()) return ToolResult.error(resolved.error());
    Path dir = resolved.path();
    if (!Files.isDirectory(dir)) return ToolResult.error("Not a directory: " + dir);
    var rules = WorkspaceFileAccess.pathRules(context);
    int skipped = 0;
    List<String> names = new ArrayList<>();
    try (var stream = Files.list(dir)) {
      for (Path path : stream.sorted().toList()) {
        if (rules.shouldSkip(context.cwd(), path)) {
          if (rules.countsAsProtectedSkip(context.cwd(), path)) skipped++;
          continue;
        }
        names.add(Files.isDirectory(path) ? path.getFileName() + "/" : path.getFileName().toString());
      }
    }
    String output = String.join("\n", names);
    String skip = com.agentcode.fs.PathRuleService.skipSummary(skipped);
    if (!skip.isBlank()) output = output + (output.isBlank() ? "" : "\n") + skip;
    return ToolResult.ok(output);
  }
}
