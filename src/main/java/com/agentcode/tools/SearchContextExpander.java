package com.agentcode.tools;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolResult;
import com.agentcode.tool.ToolResultDetails;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 为搜索和符号查询的命中补上前后文与所在方法。
 *
 * <p>命中行保持原格式，附加行使用固定前缀，按行解析命中的调用方据此跳过。
 * 只读取当前允许检索的文件，不触发敏感读取确认。
 */
public final class SearchContextExpander {
  static final int DEFAULT_LINES = 10;
  static final int MAX_LINES = 30;
  static final int MAX_HITS = 20;
  static final int BUDGET_CHARS = 40_000;
  private static final int MAX_LINE_CHARS = 240;
  private static final int NOTE_RESERVE = 80;
  private static final int MAX_LOOKBACK = 400;

  private static final Pattern IMPORT = Pattern.compile(
      "^\\s*(import\\s|package\\s|using\\s+[\\w.]+\\s*;|#\\s*include\\b|from\\s+\\S+\\s+import\\b)");
  private static final Pattern PY_DEF = Pattern.compile("^\\s*(?:async\\s+)?def\\s+(\\w+)");
  private static final List<Pattern> BRACE_DECLS = List.of(
      Pattern.compile("\\bfunc\\s+(?:\\([^)]*\\)\\s*)?(\\w+)"),
      Pattern.compile("\\b(?:fun|fn)\\s+(?:<[^>]*>\\s*)?(?:[\\w.<>]+\\.)?(\\w+)\\s*[(<]"),
      Pattern.compile("\\bfunction\\s*\\*?\\s*([\\w$]+)\\s*[(<]"),
      Pattern.compile("\\b(?:const|let|var)\\s+([\\w$]+)\\s*(?::[^=]+)?=\\s*(?:async\\s*)?(?:function\\b|\\([^)]*\\)\\s*(?::[^=]+)?=>|[\\w$]+\\s*=>)"),
      // Java、C# 等带返回类型的声明。
      Pattern.compile("^\\s*(?:@\\w+(?:\\([^)]*\\))?\\s+)*(?:(?:public|protected|private|internal|static|final|abstract|synchronized|native|default|override|virtual|async|sealed)\\s+)*(?:<[^>]+>\\s+)?[\\w$.]+(?:<[^;=()]*>)?(?:\\[\\])*\\??\\s+([\\w$]+)\\s*\\("),
      Pattern.compile("^\\s*(?:public|protected|private|internal)\\s+([A-Z]\\w*)\\s*\\("),
      Pattern.compile("^\\s*(?:public\\s+|private\\s+|protected\\s+|static\\s+|async\\s+)*([\\w$]+)\\s*\\([^;]*\\)\\s*(?::\\s*[^{=]+)?\\{\\s*$"));
  private static final Set<String> KEYWORDS = Set.of(
      "if", "for", "while", "switch", "catch", "return", "new", "else", "try", "synchronized",
      "do", "throw", "case", "function", "await", "yield", "with", "foreach", "using", "lock", "when", "match");
  private static final Pattern NOT_DECL = Pattern.compile(
      "^\\s*(return|new|throw|else|case|yield|await|import|package|class|interface|enum|record|struct)\\b|^\\s*(//|\\*|/\\*)");
  private static final Set<String> BRACE_EXTENSIONS = Set.of(
      "java", "kt", "kts", "scala", "groovy", "gradle", "js", "jsx", "mjs", "cjs", "ts", "tsx", "vue",
      "go", "rs", "c", "h", "cc", "cpp", "hpp", "cs", "php", "swift", "dart");

  /** 一个命中。{@code text} 是该工具原有的单行输出。 */
  record Hit(String path, int line, String text) {
  }

  record Expanded(String text, List<String> readPaths) {
    ToolResult toResult(String output) {
      ToolResult result = ToolResult.ok(output);
      return readPaths.isEmpty() ? result : result.withDetails(new ToolResultDetails(readPaths));
    }
  }

  /** {@code lines} 为 0 表示不展开。 */
  record Options(int lines, String error) {
    boolean enabled() {
      return lines > 0;
    }
  }

  private SearchContextExpander() {
  }

  static void addSchema(ObjectNode props) {
    props.set("withContext", JsonSchemas.booleanProp(
        "When true, include surrounding code and the enclosing method for up to 20 hits. "
            + "Use it to understand behavior or call timing without extra read_file calls (default: false)"));
    props.set("contextLines", JsonSchemas.integerProp(
        "Lines of context before and after each hit, 1-30 (default: 10). Implies withContext=true"));
  }

  static Options options(JsonNode input) {
    String flag = JsonSchemas.has(input, "withContext") ? "withContext" : "with_context";
    String count = JsonSchemas.has(input, "contextLines") ? "contextLines" : "context_lines";
    boolean hasFlag = JsonSchemas.has(input, flag);
    boolean on = JsonSchemas.bool(input, flag, false);
    if (!JsonSchemas.has(input, count)) return new Options(on ? DEFAULT_LINES : 0, null);
    if (hasFlag && !on) return new Options(0, "contextLines cannot be used with withContext=false");
    int lines = JsonSchemas.integer(input, count, -1);
    if (lines < 1 || lines > MAX_LINES) return new Options(0, "contextLines must be between 1 and 30");
    return new Options(lines, null);
  }

  /** 附加行和说明行不是命中。必须传入未去除首部空白的原始行。 */
  public static boolean isContextLine(String rawLine) {
    return rawLine != null
        && (rawLine.startsWith("  |") || rawLine.startsWith("  >") || rawLine.startsWith("[其余 "));
  }

  private static final class Segment {
    final String path;
    final List<String> source;
    final List<Hit> hits = new ArrayList<>();
    int from;
    int to;

    Segment(String path, List<String> source, int from, int to) {
      this.path = path;
      this.source = source;
      this.from = from;
      this.to = to;
    }
  }

  static Expanded expand(ToolContext context, List<Hit> hits, int radius, boolean skipImports, int reserved) {
    Path root = CanonicalPath.resolve(context.cwd());
    PathRuleService rules = WorkspaceFileAccess.pathRules(context);
    Map<String, List<String>> files = new HashMap<>();
    int used = reserved + NOTE_RESERVE;
    for (Hit hit : hits) used += hit.text().length() + 1;

    // 每个位置要么是一段，要么是单行命中；被并入前面段的位置留空。
    List<Object> layout = new ArrayList<>();
    List<Segment> segments = new ArrayList<>();
    int chosen = 0;
    int skipped = 0;
    for (Hit hit : hits) {
      List<String> source = files.computeIfAbsent(hit.path(), p -> load(context, rules, root, p));
      if (hit.line() < 1 || hit.line() > source.size()) {
        layout.add(hit);
        skipped++;
        continue;
      }
      if (skipImports && IMPORT.matcher(source.get(hit.line() - 1)).find()) {
        layout.add(hit);
        continue;
      }
      if (chosen >= MAX_HITS) {
        layout.add(hit);
        skipped++;
        continue;
      }
      chosen++;
      int from = Math.max(1, hit.line() - radius);
      int to = Math.min(source.size(), hit.line() + radius);
      Segment target = null;
      for (Segment segment : segments) {
        if (segment.path.equals(hit.path()) && from <= segment.to + 1 && to >= segment.from - 1) {
          target = segment;
          break;
        }
      }
      if (target == null) {
        target = new Segment(hit.path(), source, from, to);
        segments.add(target);
        layout.add(target);
      } else {
        target.from = Math.min(target.from, from);
        target.to = Math.max(target.to, to);
      }
      target.hits.add(hit);
    }

    List<String> out = new ArrayList<>();
    Set<String> read = new LinkedHashSet<>();
    boolean full = used > BUDGET_CHARS;
    for (Object item : layout) {
      if (item instanceof Hit hit) {
        out.add(hit.text());
        continue;
      }
      Segment segment = (Segment) item;
      for (Hit hit : segment.hits) out.add(hit.text());
      String body = full ? null : render(segment);
      if (body == null || used + body.length() + 1 > BUDGET_CHARS) {
        full = true;
        skipped += segment.hits.size();
        continue;
      }
      used += body.length() + 1;
      out.add(body);
      read.add(segment.path);
    }
    if (skipped > 0) {
      out.add("[其余 " + skipped + " 个命中未带上下文。请缩小范围，或用 read_file 单独读取。]");
    }
    return new Expanded(String.join("\n", out), List.copyOf(read));
  }

  private static List<String> load(ToolContext context, PathRuleService rules, Path root, String path) {
    try {
      Path file = CanonicalPath.resolve(root.resolve(path));
      if (!file.startsWith(root) || rules.shouldSkip(root, file)) return List.of();
      if (context.permissions() != null && !context.permissions().canRead(file)) return List.of();
      if (!Files.isRegularFile(file) || Files.size(file) > WorkspaceFileAccess.MAX_FILE_BYTES) return List.of();
      return Files.readAllLines(file);
    } catch (Exception unreadable) {
      return List.of();
    }
  }

  private static String render(Segment segment) {
    TreeSet<Integer> marks = new TreeSet<>();
    for (Hit hit : segment.hits) marks.add(hit.line());
    List<String> out = new ArrayList<>();
    Set<Integer> announced = new LinkedHashSet<>();
    for (int mark : marks) {
      String method = enclosingMethod(segment.path, segment.source, mark, announced);
      if (method != null) out.add("  | " + method);
    }
    for (int n = segment.from; n <= segment.to; n++) {
      out.add((marks.contains(n) ? "  >  " : "  |  ") + n + "  " + clip(segment.source.get(n - 1)));
    }
    return String.join("\n", out);
  }

  private static String clip(String line) {
    return line.length() <= MAX_LINE_CHARS ? line : line.substring(0, MAX_LINE_CHARS) + "...";
  }

  private static String enclosingMethod(String path, List<String> source, int line, Set<Integer> announced) {
    int dot = path.lastIndexOf('.');
    String ext = dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
    boolean python = ext.equals("py");
    if (!python && !BRACE_EXTENSIONS.contains(ext)) return null;
    int at = line - 1;
    if (declaration(source.get(at), python) != null) return null;
    int found = python ? pythonOwner(source, at) : braceOwner(source, at);
    if (found < 0 || !announced.add(found)) return null;
    String decl = source.get(found);
    return "所在方法 " + declaration(decl, python) + "（第 " + (found + 1) + " 行） " + clip(decl.strip());
  }

  private static String declaration(String line, boolean python) {
    if (line.length() > 400) return null;
    if (python) {
      Matcher m = PY_DEF.matcher(line);
      return m.find() ? m.group(1) : null;
    }
    if (line.indexOf('(') < 0 || NOT_DECL.matcher(line).find()) return null;
    String stripped = line.strip();
    if (stripped.endsWith(";") || stripped.endsWith(",")) return null;
    for (Pattern pattern : BRACE_DECLS) {
      Matcher m = pattern.matcher(line);
      if (!m.find()) continue;
      String name = m.group(1);
      String first = stripped.split("[\\s(]", 2)[0];
      if (KEYWORDS.contains(name) || KEYWORDS.contains(first) && !first.equals("function")) continue;
      return name;
    }
    return null;
  }

  private static int pythonOwner(List<String> source, int at) {
    int indent = indent(source.get(at));
    for (int i = at - 1; i >= 0 && i >= at - MAX_LOOKBACK && indent > 0; i--) {
      String line = source.get(i);
      if (line.isBlank() || line.strip().startsWith("#")) continue;
      int current = indent(line);
      if (current >= indent) continue;
      if (PY_DEF.matcher(line).find()) return i;
      if (line.strip().startsWith("class ")) return -1;
      indent = current;
    }
    return -1;
  }

  private static int indent(String line) {
    int n = 0;
    while (n < line.length() && Character.isWhitespace(line.charAt(n))) n++;
    return n;
  }

  /** 向上回溯，只有仍包住命中行的花括号块对应的声明才算所在方法。 */
  private static int braceOwner(List<String> source, int at) {
    int depth = 0;
    for (int i = at - 1; i >= 0 && i >= at - MAX_LOOKBACK; i--) {
      String code = stripNoise(source.get(i));
      boolean opened = false;
      for (int c = code.length() - 1; c >= 0; c--) {
        char ch = code.charAt(c);
        if (ch == '}') depth++;
        else if (ch == '{') {
          if (depth > 0) depth--;
          else opened = true;
        }
      }
      if (!opened) continue;
      if (declaration(source.get(i), false) != null) return i;
      // 多行签名：声明在左花括号上方几行。
      for (int j = i; j > 0 && j > i - 6; j--) {
        String previous = source.get(j - 1).strip();
        if (previous.isEmpty() || previous.endsWith(";") || previous.endsWith("{") || previous.endsWith("}")
            || previous.endsWith("*/")) break;
        if (declaration(source.get(j - 1), false) != null) return j - 1;
      }
    }
    return -1;
  }

  private static String stripNoise(String line) {
    String stripped = line.strip();
    if (stripped.startsWith("//") || stripped.startsWith("*") || stripped.startsWith("/*")) return "";
    return line.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])'", "").replaceAll("//.*$", "");
  }
}
