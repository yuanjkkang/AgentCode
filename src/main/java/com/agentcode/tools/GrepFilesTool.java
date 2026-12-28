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
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** 在工作区内按普通文本或正则搜索文件内容。 */
public class GrepFilesTool implements ToolDefinition {
  private static final int DEFAULT_MAX_RESULTS = 100;
  private static final int MAX_LINE_CHARS = 240;

  @Override public String name() { return "grep_files"; }
  @Override public String description() {
    return "Search text files by substring or regular expression.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("pattern", JsonSchemas.stringProp("Search substring or regular expression"));
    props.set("path", JsonSchemas.stringProp("Directory to search in (default: workspace root)"));
    props.set("glob", JsonSchemas.stringProp("Optional filename glob, for example *.java"));
    props.set("regex", JsonSchemas.booleanProp("When true, treat pattern as a regular expression"));
    props.set("maxResults", JsonSchemas.integerProp("Maximum matches to return (default: 100)"));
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
    boolean regex = JsonSchemas.bool(input, "regex", false);
    Pattern compiled = null;
    if (regex) {
      try {
        compiled = Pattern.compile(pattern);
      } catch (PatternSyntaxException invalid) {
        return ToolResult.error("invalid regex: " + invalid.getDescription());
      }
    }
    String glob = JsonSchemas.text(input, "glob", "");
    int maxResults = JsonSchemas.integerAny(input, DEFAULT_MAX_RESULTS, "maxResults", "max_results");
    if (maxResults < 1) return ToolResult.error("maxResults must be >= 1");

    List<String> matches = new ArrayList<>();
    boolean truncated = false;
    int skipped = 0;
    var rules = WorkspaceFileAccess.pathRules(context);
    try (var paths = Files.walk(root, WorkspaceFileAccess.MAX_WALK_DEPTH)) {
      for (Path file : paths.filter(Files::isRegularFile).toList()) {
        if (rules.shouldSkip(context.cwd(), file)) {
          if (rules.countsAsProtectedSkip(context.cwd(), file)) skipped++;
          continue;
        }
        if (!WorkspaceFileAccess.matchesGlob(root, file, glob) || !context.permissions().canRead(file)) {
          continue;
        }
        try {
          if (Files.size(file) > WorkspaceFileAccess.MAX_FILE_BYTES) continue;
          int lineNo = 0;
          for (String line : Files.readAllLines(file)) {
            lineNo++;
            if (!matches(line, pattern, compiled)) continue;
            matches.add(root.relativize(file) + ":" + lineNo + ": " + truncate(line));
            if (matches.size() >= maxResults) {
              truncated = true;
              break;
            }
          }
        } catch (Exception ignored) {
          // 跳过二进制或无法读取的文件。
        }
        if (truncated) break;
      }
    }
    String skip = com.agentcode.fs.PathRuleService.skipSummary(skipped);
    if (matches.isEmpty()) {
      String path = JsonSchemas.text(input, "path", ".");
      String output = "没有匹配。pattern=" + pattern + " path=" + path
          + " match=" + (regex ? "regex" : "text");
      if (!regex && looksLikeRegex(pattern)) {
        output = output + "\n当前按普通文本匹配。若要按正则搜索，请把 regex 设为 true。";
      }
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

  /** 普通文本模式下，模式里出现常见正则写法时提示可打开 regex。 */
  static boolean looksLikeRegex(String pattern) {
    if (pattern == null || pattern.isBlank()) return false;
    return pattern.contains("|")
        || pattern.contains(".*")
        || pattern.contains("\\w")
        || pattern.contains("[")
        || hasUnescapedParen(pattern);
  }

  private static boolean hasUnescapedParen(String pattern) {
    for (int i = 0; i < pattern.length(); i++) {
      if (pattern.charAt(i) != '(') continue;
      if (i == 0 || pattern.charAt(i - 1) != '\\') return true;
    }
    return false;
  }

  private static boolean matches(String line, String pattern, Pattern compiled) {
    return compiled == null ? line.contains(pattern) : compiled.matcher(line).find();
  }

  private static String truncate(String line) {
    if (line.length() <= MAX_LINE_CHARS) return line;
    return line.substring(0, MAX_LINE_CHARS) + "...";
  }
}
