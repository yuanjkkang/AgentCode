package com.agentcode.render;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把 Mermaid 流程图和时序图转写成缩进的文字步骤。
 *
 * <p>只识别常见语法。遇到不认识的关键结构或未闭合的块时返回空，
 * 由调用方改为显示源码，避免给出缺步骤的错误转写。样式和点击语句被忽略，不会执行。
 */
public final class MermaidTextRenderer {
  private static final int MAX_SOURCE_CHARS = 20_000;
  private static final int MAX_STEPS = 300;

  private MermaidTextRenderer() {
  }

  /** 转写成功时首行是图的标记，其余行缩进两格。 */
  public static Optional<String> render(String source) {
    if (source == null || source.length() > MAX_SOURCE_CHARS) return Optional.empty();
    try {
      List<String> lines = contentLines(TerminalText.sanitize(source));
      if (lines.isEmpty()) return Optional.empty();
      String header = lines.getFirst();
      List<String> body = lines.subList(1, lines.size());
      if (header.matches("sequenceDiagram\\s*;?")) return Optional.of(new Sequence().render(body));
      Matcher flow = FLOW_HEADER.matcher(header);
      if (flow.matches()) {
        var statements = new ArrayList<String>();
        if (flow.group(1) != null && !flow.group(1).isBlank()) statements.add(flow.group(1));
        statements.addAll(body);
        return Optional.of(new Flowchart().render(statements));
      }
      return Optional.empty();
    } catch (RuntimeException unsupported) {
      return Optional.empty();
    }
  }

  /** 取源码中声明的图类型；识别不出时返回“未知类型”。 */
  public static String diagramType(String source) {
    List<String> lines = contentLines(TerminalText.sanitize(source));
    if (lines.isEmpty()) return "未知类型";
    Matcher type = Pattern.compile("^[A-Za-z][\\w-]{0,30}").matcher(lines.getFirst());
    return type.find() ? type.group() : "未知类型";
  }

  private static final Pattern FLOW_HEADER =
      Pattern.compile("(?:flowchart|graph)(?:\\s+(?:TB|TD|BT|RL|LR))?\\s*(?:;(.*))?");

  private static List<String> contentLines(String source) {
    var lines = new ArrayList<String>();
    String[] raw = source.split("\n");
    int i = 0;
    while (i < raw.length && raw[i].isBlank()) i++;
    // 跳过开头的 YAML 头。
    if (i < raw.length && raw[i].strip().equals("---")) {
      i++;
      while (i < raw.length && !raw[i].strip().equals("---")) i++;
      i++;
    }
    boolean inDirective = false;
    for (; i < raw.length; i++) {
      String line = raw[i].strip();
      if (inDirective) {
        if (line.contains("}%%")) inDirective = false;
        continue;
      }
      if (line.startsWith("%%{")) {
        inDirective = !line.contains("}%%");
        continue;
      }
      if (line.isEmpty() || line.startsWith("%%")) continue;
      lines.add(line);
    }
    return lines;
  }

  private static IllegalArgumentException unsupported() {
    return new IllegalArgumentException("unsupported mermaid");
  }

  private static String clean(String label) {
    String text = label.strip();
    if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
      text = text.substring(1, text.length() - 1);
    }
    if (text.length() >= 2 && text.startsWith("`") && text.endsWith("`")) {
      text = text.substring(1, text.length() - 1);
    }
    text = text.replaceAll("(?i)<br\\s*/?>", " ")
        .replaceAll("(?i)</?(b|i|u|em|strong|code|span|p|div|small|sub|sup)(\\s[^>]*)?>", "")
        .replace("#quot;", "\"").replace("&quot;", "\"")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&");
    return text.strip();
  }

  private static String indent(int depth) {
    return "  ".repeat(depth + 1);
  }

  private static String withLabel(String keyword, String label) {
    String text = clean(label);
    return text.isEmpty() ? keyword : keyword + "：" + text;
  }

  /** 时序图按出现顺序输出，块内步骤再缩进一级。 */
  private static final class Sequence {
    private static final Pattern PARTICIPANT =
        Pattern.compile("(?:create\\s+)?(?:participant|actor)\\s+(.+?)(?:\\s+as\\s+(.+))?");
    private static final Pattern MESSAGE = Pattern.compile(
        "([^:<>]+?)\\s*(<<-->>|<<->>|-->>|->>|--x|-x|--\\)|-\\)|-->|->)\\s*[+-]?\\s*([^:]+?)\\s*(?::(.*))?");
    private static final Pattern NOTE =
        Pattern.compile("(?i)note\\s+(?:left of|right of|over)\\s+([^:]+):(.*)");
    private static final Pattern BLOCK = Pattern.compile("(alt|opt|loop|par|par_over|rect|box)(?:\\s+(.*))?");
    private static final Pattern BRANCH = Pattern.compile("(else|and)(?:\\s+(.*))?");
    private static final Pattern IGNORED = Pattern.compile("(?:activate|deactivate|destroy|link|links)\\s+.*");

    private final Map<String, String> names = new LinkedHashMap<>();
    private final List<String> out = new ArrayList<>();
    private final Deque<String> blocks = new ArrayDeque<>();
    private int step;

    String render(List<String> body) {
      String title = "";
      for (String raw : body) {
        String line = raw.endsWith(";") ? raw.substring(0, raw.length() - 1).strip() : raw;
        Matcher m;
        if (line.equals("autonumber") || line.startsWith("autonumber ") || IGNORED.matcher(line).matches()) {
          continue;
        } else if (line.matches("title:?\\s+.*")) {
          title = clean(line.replaceFirst("^title:?\\s+", ""));
        } else if ((m = PARTICIPANT.matcher(line)).matches()) {
          String id = m.group(1).strip();
          if (id.contains("@{")) throw unsupported();
          names.put(id, m.group(2) == null ? clean(id) : clean(m.group(2)));
        } else if ((m = NOTE.matcher(line)).matches()) {
          var who = new ArrayList<String>();
          for (String id : m.group(1).split(",")) who.add(name(id));
          add("注（" + String.join("、", who) + "）：" + clean(m.group(2)));
        } else if ((m = BLOCK.matcher(line)).matches()) {
          String kind = m.group(1);
          String label = m.group(2) == null ? "" : m.group(2);
          String heading = switch (kind) {
            case "alt" -> withLabel("条件", label);
            case "opt" -> withLabel("可选", label);
            case "loop" -> withLabel("循环", label);
            case "par", "par_over" -> withLabel("并行", label);
            // rect 和 box 只是背景分组，不增加层级。
            default -> null;
          };
          if (heading != null) add(heading);
          blocks.push(heading == null ? "" : kind);
        } else if ((m = BRANCH.matcher(line)).matches()) {
          String open = blocks.peek();
          boolean otherwise = m.group(1).equals("else");
          String expected = otherwise ? "alt" : "par";
          if (open == null || !open.startsWith(expected)) throw unsupported();
          String keyword = otherwise ? "否则" : "同时";
          out.add(indent(depth() - 1) + withLabel(keyword, m.group(2) == null ? "" : m.group(2)));
        } else if (line.equals("end")) {
          if (blocks.isEmpty()) throw unsupported();
          blocks.pop();
        } else if ((m = MESSAGE.matcher(line)).matches()) {
          if (++step > MAX_STEPS) throw unsupported();
          String arrow = m.group(2).startsWith("<<") ? " ↔ " : " → ";
          String text = m.group(4) == null ? "" : clean(m.group(4));
          add(step + ". " + name(m.group(1)) + arrow + name(m.group(3)) + (text.isEmpty() ? "" : "：" + text));
        } else {
          throw unsupported();
        }
      }
      if (!blocks.isEmpty() || (step == 0 && names.isEmpty())) throw unsupported();
      if (out.isEmpty()) add("参与者：" + String.join("、", names.values()));
      return "[时序图]" + (title.isEmpty() ? "" : " " + title) + "\n" + String.join("\n", out);
    }

    private String name(String id) {
      return names.computeIfAbsent(id.strip(), MermaidTextRenderer::clean);
    }

    private int depth() {
      return (int) blocks.stream().filter(block -> !block.isEmpty()).count();
    }

    private void add(String text) {
      out.add(indent(depth()) + text);
    }
  }

  /** 流程图先收集全部节点，再输出，保证后声明的节点文字也能用上。 */
  private static final class Flowchart {
    private record Edge(String from, String to, String arrow, String label) {
    }

    private static final class Group {
      final String title;
      final List<Object> items = new ArrayList<>();

      Group(String title) {
        this.title = title;
      }
    }

    private static final Pattern IGNORED =
        Pattern.compile("(?:style|classDef|class|linkStyle|click|direction|accTitle|accDescr)\\b.*");
    private static final Pattern ID = Pattern.compile("[\\p{L}\\p{N}_]+(?:[-.][\\p{L}\\p{N}_]+)*");
    private static final Pattern CLASS_SUFFIX = Pattern.compile(":::[\\w-]+");
    private static final Pattern SUBGRAPH = Pattern.compile("([^\\[\\]\"]+?)\\s*\\[(.*)]");
    private static final Pattern TEXT_EDGE = Pattern.compile(
        "(<?)(?:--|==|-\\.)\\s*([^\\s\\-=.|>][^\\n]*?)\\s*(-{2,}>|-{3,}|-{2,}[xo](?=\\s)|={2,}>|={3,}|\\.+->|\\.+-)");
    private static final Pattern EDGE = Pattern.compile(
        "(<)?(-{2,}>|-{3,}|-{2,}[xo](?=[\\s|])|=+>|={3,}|-\\.+->|-\\.+-|-\\.+-[xo](?=[\\s|])|~~~)");
    private static final String[][] SHAPES = {
        {"(((", ")))"}, {"((", "))"}, {"([", "])"}, {"[[", "]]"}, {"[(", ")]"},
        {"[/", "/]"}, {"[\\", "\\]"}, {"[/", "\\]"}, {"[\\", "/]"}, {"{{", "}}"},
        {"[", "]"}, {"(", ")"}, {"{", "}"}, {">", "]"}};

    private final Map<String, String> labels = new LinkedHashMap<>();
    private final Set<String> connected = new HashSet<>();
    private final Group root = new Group("");
    private final Deque<Group> groups = new ArrayDeque<>();
    private final List<String> out = new ArrayList<>();
    private int edges;
    private int step;
    private String text;
    private int pos;

    String render(List<String> body) {
      groups.push(root);
      for (String line : body) {
        for (String statement : splitStatements(line)) statement(statement);
      }
      if (groups.size() != 1) throw unsupported();
      emit(root, 0);
      if (out.isEmpty()) throw unsupported();
      return "[流程图]\n" + String.join("\n", out);
    }

    private static List<String> splitStatements(String line) {
      var parts = new ArrayList<String>();
      int depth = 0;
      boolean quoted = false;
      int start = 0;
      for (int i = 0; i <= line.length(); i++) {
        char c = i < line.length() ? line.charAt(i) : ';';
        if (i == line.length() || (c == ';' && !quoted && depth == 0)) {
          String part = line.substring(start, i).strip();
          if (!part.isEmpty()) parts.add(part);
          start = i + 1;
        } else if (c == '"') {
          quoted = !quoted;
        } else if (!quoted) {
          if (c == '[' || c == '(' || c == '{') depth++;
          else if ((c == ']' || c == ')' || c == '}') && depth > 0) depth--;
        }
      }
      return parts;
    }

    private void statement(String statement) {
      if (IGNORED.matcher(statement).matches()) return;
      if (statement.equals("end")) {
        if (groups.size() == 1) throw unsupported();
        groups.pop();
        return;
      }
      if (statement.startsWith("subgraph ")) {
        String spec = statement.substring(9).strip();
        Matcher m = SUBGRAPH.matcher(spec);
        String id = m.matches() ? m.group(1).strip() : clean(spec);
        String title = m.matches() ? clean(m.group(2)) : id;
        labels.put(id, title);
        connected.add(id);
        var group = new Group(title);
        groups.peek().items.add(group);
        groups.push(group);
        return;
      }
      text = statement;
      pos = 0;
      List<String> from = nodes();
      skipSpaces();
      if (pos == text.length()) {
        for (String id : from) groups.peek().items.add(id);
        return;
      }
      while (pos < text.length()) {
        String[] edge = edge();
        skipSpaces();
        List<String> to = nodes();
        for (String a : from) {
          for (String b : to) {
            if (++edges > MAX_STEPS) throw unsupported();
            connected.add(a);
            connected.add(b);
            groups.peek().items.add(new Edge(a, b, edge[0], edge[1]));
          }
        }
        from = to;
        skipSpaces();
      }
    }

    private void emit(Group group, int depth) {
      var shown = new HashSet<String>();
      for (Object item : group.items) {
        if (item instanceof Group child) {
          out.add(indent(depth) + "[分组] " + child.title);
          emit(child, depth + 1);
        } else if (item instanceof Edge edge) {
          out.add(indent(depth) + (++step) + ". " + labels.get(edge.from()) + " " + edge.arrow() + " "
              + labels.get(edge.to()) + (edge.label().isEmpty() ? "" : "（" + edge.label() + "）"));
        } else if (item instanceof String id && shown.add(id)) {
          // 子图里单独声明的节点要列出来，否则看不出它属于哪个分组。
          if (group != root || !connected.contains(id)) out.add(indent(depth) + "• " + labels.get(id));
        }
      }
    }

    private List<String> nodes() {
      var ids = new ArrayList<String>();
      ids.add(node());
      skipSpaces();
      while (pos < text.length() && text.charAt(pos) == '&') {
        pos++;
        skipSpaces();
        ids.add(node());
        skipSpaces();
      }
      return ids;
    }

    private String node() {
      Matcher m = matchAt(ID);
      if (m == null) throw unsupported();
      String id = m.group();
      pos = m.end();
      labels.putIfAbsent(id, id);
      skipSpaces();
      if (text.startsWith("@{", pos)) throw unsupported();
      if (pos < text.length() && "[({>".indexOf(text.charAt(pos)) >= 0) {
        labels.put(id, clean(shape()));
      }
      Matcher suffix = matchAt(CLASS_SUFFIX);
      if (suffix != null) pos = suffix.end();
      return id;
    }

    private String shape() {
      for (String[] shape : SHAPES) {
        if (!text.startsWith(shape[0], pos)) continue;
        int start = pos + shape[0].length();
        int search = start;
        while (search < text.length() && text.charAt(search) == ' ') search++;
        if (search < text.length() && text.charAt(search) == '"') {
          int close = text.indexOf('"', search + 1);
          if (close < 0) throw unsupported();
          search = close + 1;
        } else {
          search = start;
        }
        int end = text.indexOf(shape[1], search);
        if (end < 0) continue;
        pos = end + shape[1].length();
        return text.substring(start, end);
      }
      throw unsupported();
    }

    private String[] edge() {
      Matcher m = matchAt(EDGE);
      String symbol;
      String label = "";
      boolean both;
      if (m != null) {
        both = m.group(1) != null;
        symbol = m.group(2);
        pos = m.end();
        int save = pos;
        skipSpaces();
        if (pos < text.length() && text.charAt(pos) == '|') {
          int end = text.indexOf('|', pos + 1);
          if (end < 0) throw unsupported();
          label = clean(text.substring(pos + 1, end));
          pos = end + 1;
        } else {
          pos = save;
        }
      } else {
        m = matchAt(TEXT_EDGE);
        if (m == null) throw unsupported();
        both = !m.group(1).isEmpty();
        label = clean(m.group(2));
        symbol = m.group(3);
        pos = m.end();
      }
      String arrow;
      if (both) arrow = "↔";
      else if (symbol.contains(".")) arrow = symbol.endsWith("-") ? "┄" : "⇢";
      else if (symbol.endsWith(">") || symbol.endsWith("x") || symbol.endsWith("o")) {
        arrow = symbol.startsWith("=") ? "⇒" : "→";
      } else arrow = "—";
      return new String[] {arrow, label};
    }

    private Matcher matchAt(Pattern pattern) {
      Matcher m = pattern.matcher(text).region(pos, text.length());
      return m.lookingAt() ? m : null;
    }

    private void skipSpaces() {
      while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
    }
  }
}
