package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.fs.WorkspaceRelativePath;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 在工作区内按普通文本或正则搜索文件内容。
 *
 * <p>未声明 {@code regex} 且普通文本落空、模式又像正则时，自动按正则再搜一次。
 * 本类不保存调用状态，同一轮的重复搜索由循环缓存。
 */
public class GrepFilesTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return WorkspaceFileAccess.canReadInParallel(context, input);
  }

  private static final int DEFAULT_MAX_RESULTS = 100;
  private static final int MAX_LINE_CHARS = 240;
  public static final String CORRECTED_NOTICE = "普通文本没有匹配，已按正则再搜。";
  public static final String CORRECTED_EMPTY_NOTICE =
      "普通文本没有匹配，已按正则再搜，仍没有匹配。下一步：换一个更具体的模式，或先读已有文件。";
  private static final Pattern HIT_LINE = Pattern.compile("^(.+?):\\d+:(?: |$)");

  @Override public String name() { return "grep_files"; }
  @Override public String description() {
    return "Search text files by substring or regular expression. Set withContext=true to include surrounding code.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("pattern", JsonSchemas.stringProp("Search substring or regular expression"));
    props.set("path", JsonSchemas.stringProp("Directory to search in (default: workspace root)"));
    props.set("glob", JsonSchemas.stringProp("Optional filename glob, for example *.java"));
    props.set("regex", JsonSchemas.booleanProp("When true, treat pattern as a regular expression. When false, match plain text only. When omitted, plain text is tried first and an obvious regex is retried as regex if nothing matches."));
    props.set("maxResults", JsonSchemas.integerProp("Maximum matches to return (default: 100)"));
    SearchContextExpander.addSchema(props);
    return JsonSchemas.required(schema, "pattern");
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) throws Exception {
    String pattern = JsonSchemas.text(input, "pattern", "");
    if (pattern.isBlank()) return ToolResult.error("pattern is required");
    SearchContextExpander.Options options = SearchContextExpander.options(input);
    if (options.error() != null) return ToolResult.error(options.error());
    WorkspaceFileAccess.ResolvedPath resolved = WorkspaceFileAccess.resolveReadable(
        context, JsonSchemas.text(input, "path", "."));
    if (!resolved.ok()) return ToolResult.error(resolved.error());
    Path root = resolved.path();
    boolean declared = JsonSchemas.has(input, "regex");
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
    int maxResults = maxResults(input);
    if (maxResults < 1) return ToolResult.error("maxResults must be >= 1");

    Scan scan = scan(context, root, glob, maxResults, pattern, compiled);
    boolean corrected = false;
    if (scan.matches().isEmpty() && !declared && looksLikeRegex(pattern)) {
      Pattern fallback = compileOrNull(pattern);
      if (fallback != null) {
        scan = scan(context, root, glob, maxResults, pattern, fallback);
        corrected = true;
      }
    }
    String skip = com.agentcode.fs.PathRuleService.skipSummary(scan.skipped());
    if (scan.matches().isEmpty()) {
      String path = JsonSchemas.text(input, "path", ".");
      String output = "没有匹配。pattern=" + pattern + " path=" + path
          + " match=" + (regex || corrected ? "regex" : "text");
      if (corrected) {
        output = output + "\n" + CORRECTED_EMPTY_NOTICE;
      } else if (!regex && looksLikeRegex(pattern)) {
        output = output + "\n当前按普通文本匹配。若要按正则搜索，请把 regex 设为 true。";
      }
      if (!skip.isBlank()) output = output + "\n" + skip;
      return ToolResult.ok(output);
    }
    SearchContextExpander.Expanded expanded = options.enabled()
        ? SearchContextExpander.expand(context, scan.hits(), options.lines(), false, 200)
        : new SearchContextExpander.Expanded(String.join("\n", scan.matches()), List.of());
    String output = expanded.text();
    if (corrected) output = CORRECTED_NOTICE + "\n" + output;
    if (scan.truncated()) {
      output = output + "\n[truncated: maxResults=" + maxResults + "]";
    }
    if (!skip.isBlank()) output = output + "\n" + skip;
    return expanded.toResult(output);
  }

  private record Scan(List<String> matches, List<SearchContextExpander.Hit> hits, boolean truncated, int skipped) {
  }

  private static Scan scan(ToolContext context, Path root, String glob, int maxResults,
      String pattern, Pattern compiled) throws Exception {
    List<String> matches = new ArrayList<>();
    List<SearchContextExpander.Hit> hits = new ArrayList<>();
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
          String shown = null;
          for (String line : Files.readAllLines(file)) {
            lineNo++;
            if (!matches(line, pattern, compiled)) continue;
            // 命中路径相对工作区根，子目录搜索的结果也能直接交给 read_file。
            if (shown == null) shown = WorkspaceRelativePath.normalize(context.cwd(), file.toString());
            if (shown.isEmpty()) break;
            String text = shown + ":" + lineNo + ": " + truncate(line);
            matches.add(text);
            hits.add(new SearchContextExpander.Hit(shown, lineNo, text));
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
    return new Scan(matches, hits, truncated, skipped);
  }

  /** 自动纠正时正则非法不算调用失败，保留普通文本的结果。 */
  private static Pattern compileOrNull(String pattern) {
    try {
      return Pattern.compile(pattern);
    } catch (PatternSyntaxException invalid) {
      return null;
    }
  }

  private static int maxResults(JsonNode input) {
    return JsonSchemas.integerAny(input, DEFAULT_MAX_RESULTS, "maxResults", "max_results");
  }

  /** 同一轮里判断两次搜索是否完全相同的键。未声明搜法与显式普通文本是不同的键。 */
  public static List<String> searchKey(Path cwd, JsonNode input) {
    String rawScope = JsonSchemas.text(input, "path", ".");
    String scope = WorkspaceRelativePath.normalize(cwd, rawScope);
    String mode = JsonSchemas.has(input, "regex")
        ? (JsonSchemas.bool(input, "regex", false) ? "regex" : "text")
        : "auto";
    return List.of(JsonSchemas.text(input, "pattern", ""), scope, JsonSchemas.text(input, "glob", ""),
        mode, Integer.toString(maxResults(input)), contextKey(input));
  }

  private static String contextKey(JsonNode input) {
    SearchContextExpander.Options options = SearchContextExpander.options(input);
    return options.error() != null ? options.error() : Integer.toString(options.lines());
  }

  /** 取出需要在过程里展示的纠正说明；没有时返回空字符串。 */
  public static String correctionNotice(String output) {
    if (output == null) return "";
    if (output.startsWith(CORRECTED_NOTICE + "\n")) return CORRECTED_NOTICE;
    if (output.startsWith("没有匹配") && output.contains("\n" + CORRECTED_EMPTY_NOTICE)) {
      return CORRECTED_EMPTY_NOTICE;
    }
    return "";
  }

  /** 从搜索结果里取出命中路径。没有匹配、截断、跳过和其他说明行都不算路径。 */
  public static List<String> hitPaths(String output) {
    if (output == null || output.isBlank()) return List.of();
    LinkedHashSet<String> paths = new LinkedHashSet<>();
    for (String line : output.split("\n")) {
      if (line.startsWith("没有匹配")) return List.of();
      if (SearchContextExpander.isContextLine(line)) continue;
      Matcher matcher = HIT_LINE.matcher(line);
      if (matcher.find()) paths.add(matcher.group(1));
    }
    return List.copyOf(paths);
  }

  /** 普通文本模式下，模式里出现常见正则写法时提示可打开 regex。 */
  static boolean looksLikeRegex(String pattern) {
    if (pattern == null || pattern.isBlank()) return false;
    return pattern.contains("|")
        || pattern.contains(".*")
        || pattern.contains("\\.")
        || pattern.contains("\\w")
        || pattern.contains("[")
        || pattern.contains("\\(")
        || pattern.contains("\\)")
        || pattern.contains("\\s")
        || pattern.contains("\\d")
        || pattern.contains("\\b")
        || pattern.contains(".+")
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
