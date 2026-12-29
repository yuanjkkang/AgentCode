package com.agentcode.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.autolink.AutolinkType;
import org.commonmark.ext.gfm.strikethrough.Strikethrough;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.Emphasis;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.ListBlock;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.node.ThematicBreak;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

/**
 * 把 Markdown 排成终端文本。
 *
 * <p>TUI 的命令输出也经过这里，所以段落内的换行、缩进和块间空行都按原文保留，
 * 缩进代码块和 HTML 块按普通段落处理。普通段落不主动折行，交给终端或 TUI；
 * 宽度只约束表格和分隔线。解析失败时退回过滤后的原文。
 */
public final class TerminalMarkdownRenderer {
  /** 调用方拿不到终端宽度时使用。 */
  public static final int DEFAULT_WIDTH = 100;

  private static final int MIN_COLUMN_WIDTH = 6;
  private static final Parser PARSER = Parser.builder()
      .enabledBlockTypes(Set.of(BlockQuote.class, Heading.class, FencedCodeBlock.class,
          ThematicBreak.class, ListBlock.class))
      .extensions(List.of(
          TablesExtension.create(),
          // 单个波浪号常用来表示范围，例如 ~10。
          StrikethroughExtension.builder().requireTwoTildes(true).build(),
          TaskListItemsExtension.create(),
          AutolinkExtension.builder().linkTypes(AutolinkType.URL, AutolinkType.WWW, AutolinkType.EMAIL).build()))
      .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
      .build();
  private static final Pattern ATX = Pattern.compile("#{1,6}(\\s|$).*");
  private static final Pattern ORDERED = Pattern.compile("\\d{1,9}[.)]");
  // 中文标点紧贴星号时 commonmark 不认加粗，这里补上。
  private static final Pattern LOOSE_BOLD = Pattern.compile("\\*\\*([^*\\s](?:[^*]*[^*\\s])?)\\*\\*");
  private static final Pattern BREAK_TAG = Pattern.compile("(?i)<br\\s*/?>");

  private TerminalMarkdownRenderer() {
  }

  public static String render(String text, int width, boolean color) {
    if (text == null) return "";
    String clean = TerminalText.sanitize(text);
    if (clean.isBlank()) return clean;
    try {
      return String.join("\n", renderLines(clean, width, color));
    } catch (RuntimeException | StackOverflowError error) {
      return clean;
    }
  }

  /** 输入必须已经过滤。输出不含首尾空行。 */
  static List<String> renderLines(String clean, int width, boolean color) {
    var layout = new Layout(clean, color);
    var result = new ArrayList<String>();
    for (Line line : layout.children(PARSER.parse(clean), width > 0 ? width : DEFAULT_WIDTH)) {
      result.add(line.prefix() + line.content().encode(color));
    }
    return result;
  }

  static String codeHeader(String language, boolean color) {
    return StyledLine.of(language.isEmpty() ? "╭─" : "╭─ " + language, StyledLine.DIM).encode(color);
  }

  static String codeLine(String code, boolean color) {
    return StyledLine.of("│", StyledLine.DIM).append(code.isEmpty() ? "" : " " + code, "").encode(color);
  }

  static String codeFooter(boolean color) {
    return StyledLine.of("╰─", StyledLine.DIM).encode(color);
  }

  static String language(String info) {
    String trimmed = TerminalText.sanitize(info).strip();
    int space = 0;
    while (space < trimmed.length() && !Character.isWhitespace(trimmed.charAt(space))) space++;
    return trimmed.substring(0, space);
  }

  static boolean isMermaid(String language) {
    return language.toLowerCase(Locale.ROOT).equals("mermaid");
  }

  /**
   * 一行排版结果。{@code lazyColumn} 非负表示这是列表后没有缩进的续行，
   * 外层列表不再给它加缩进，保持命令输出原有的对齐。
   */
  private record Line(String prefix, StyledLine content, int lazyColumn) {
    Line(StyledLine content) {
      this("", content, -1);
    }

    Line indented(int columns) {
      return columns <= 0 ? this : new Line(" ".repeat(columns) + prefix, content, lazyColumn);
    }
  }

  private static final class Layout {
    private final String[] source;
    private final boolean color;

    Layout(String text, boolean color) {
      this.source = text.split("\n", -1);
      this.color = color;
    }

    List<Line> children(Node parent, int width) {
      var lines = new ArrayList<Line>();
      int lastLine = -1;
      for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
        if (child instanceof TaskListItemMarker) continue;
        int first = firstLine(child);
        if (lastLine >= 0 && first > lastLine + 1) {
          for (int i = lastLine + 1; i < first; i++) lines.add(new Line(new StyledLine()));
        }
        lines.addAll(block(child, width));
        if (first >= 0) lastLine = lastLine(child);
      }
      return lines;
    }

    private List<Line> block(Node node, int width) {
      if (node instanceof Paragraph) return paragraph(node);
      if (node instanceof Heading heading) return heading(heading, width);
      if (node instanceof ListBlock list) return list(list, width);
      if (node instanceof BlockQuote) return quote(node, width);
      if (node instanceof FencedCodeBlock code) return code(code);
      if (node instanceof TableBlock) return table(node, width);
      if (node instanceof ThematicBreak) {
        return List.of(new Line(StyledLine.of("─".repeat(Math.max(3, Math.min(width, 60))), StyledLine.DIM)));
      }
      if (node instanceof LinkReferenceDefinition) return verbatim(node);
      return node.getFirstChild() == null ? verbatim(node) : children(node, width);
    }

    private List<Line> verbatim(Node node) {
      var lines = new ArrayList<Line>();
      for (SourceSpan span : node.getSourceSpans()) {
        lines.add(new Line(StyledLine.of(spanText(span).strip(), "")));
      }
      return lines;
    }

    private List<Line> paragraph(Node node) {
      List<StyledLine> rendered = inline(node, "");
      List<SourceSpan> spans = node.getSourceSpans();
      boolean inList = node.getParent() != null && node.getParent().getParent() instanceof ListBlock;
      var lines = new ArrayList<Line>();
      for (int i = 0; i < rendered.size(); i++) {
        if (rendered.size() != spans.size()) {
          lines.add(new Line(rendered.get(i)));
          continue;
        }
        SourceSpan span = spans.get(i);
        int base = span.getColumnIndex();
        String raw = source[span.getLineIndex()];
        int content = base;
        while (content < raw.length() && (raw.charAt(content) == ' ' || raw.charAt(content) == '\t')) content++;
        if (inList && i > 0 && base < spans.getFirst().getColumnIndex()) {
          lines.add(new Line(" ".repeat(columns(raw, base, content)), rendered.get(i), base));
        } else {
          lines.add(new Line(rendered.get(i)).indented(columns(raw, base, content)));
        }
      }
      return lines;
    }

    private List<Line> heading(Heading heading, int width) {
      List<SourceSpan> spans = heading.getSourceSpans();
      if (!spans.isEmpty() && !ATX.matcher(spanText(spans.getFirst()).strip()).matches()) {
        // 下划线式标题多半是命令输出里的分隔线，正文保持原样。
        var lines = new ArrayList<Line>();
        List<StyledLine> rendered = inline(heading, "");
        for (int i = 0; i < rendered.size(); i++) {
          SourceSpan span = spans.get(Math.min(i, spans.size() - 1));
          String raw = spanText(span);
          lines.add(new Line(rendered.get(i)).indented(raw.length() - raw.stripLeading().length()));
        }
        String underline = spanText(spans.getLast()).strip();
        lines.add(new Line(underline.startsWith("-")
            ? StyledLine.of("─".repeat(Math.max(3, Math.min(width, 60))), StyledLine.DIM)
            : StyledLine.of(underline, StyledLine.DIM)));
        return lines;
      }
      String style = switch (heading.getLevel()) {
        case 1 -> StyledLine.BOLD + StyledLine.CYAN + StyledLine.UNDERLINE;
        case 2 -> StyledLine.BOLD + StyledLine.CYAN;
        case 3 -> StyledLine.BOLD + StyledLine.BLUE;
        default -> StyledLine.BOLD;
      };
      return inline(heading, style).stream().map(Line::new).toList();
    }

    private List<Line> quote(Node node, int width) {
      var lines = new ArrayList<Line>();
      for (Line line : children(node, Math.max(1, width - 2))) {
        var content = StyledLine.of("│", StyledLine.DIM);
        if (!line.content().isEmpty()) {
          content.append(" " + line.prefix(), "").append(line.content().withStyle(StyledLine.DIM));
        }
        lines.add(new Line(content));
      }
      return lines;
    }

    private List<Line> list(ListBlock list, int width) {
      var lines = new ArrayList<Line>();
      int number = list instanceof OrderedList ordered && ordered.getMarkerStartNumber() != null
          ? ordered.getMarkerStartNumber() : 1;
      int lastLine = -1;
      for (Node item = list.getFirstChild(); item != null; item = item.getNext(), number++) {
        int first = firstLine(item);
        if (lastLine >= 0 && first > lastLine + 1) {
          for (int i = lastLine + 1; i < first; i++) lines.add(new Line(new StyledLine()));
        }
        if (first >= 0) lastLine = lastLine(item);

        String raw = first >= 0 ? spanText(item.getSourceSpans().getFirst()) : "";
        int lead = raw.length() - raw.stripLeading().length();
        String markerText = raw.substring(lead);
        StyledLine marker;
        if (list instanceof OrderedList ordered) {
          // 保留原文编号，流式逐行输出时才与整体排版一致。
          Matcher m = ORDERED.matcher(markerText);
          String delimiter = ordered.getMarkerDelimiter() == null ? "." : ordered.getMarkerDelimiter();
          marker = StyledLine.of(m.lookingAt() ? m.group() : number + delimiter, "");
        } else {
          String bullet = list instanceof BulletList b && "+".equals(b.getMarker()) ? "+" : "•";
          marker = StyledLine.of(bullet, StyledLine.YELLOW);
        }
        if (item.getFirstChild() instanceof TaskListItemMarker task) {
          if (list instanceof BulletList) marker = new StyledLine();
          else marker.append(" ", "");
          marker.append(task.isChecked() ? "☑" : "☐", task.isChecked() ? StyledLine.GREEN : StyledLine.YELLOW);
        }
        int hang = marker.width() + 1;
        int available = Math.max(1, width - lead - hang);
        List<Line> body = children(item, available);
        if (body.isEmpty()) {
          lines.add(new Line(marker).indented(lead));
          continue;
        }
        boolean startsLater = first >= 0 && firstBodyLine(item) > first;
        if (startsLater) lines.add(new Line(marker).indented(lead));
        for (int i = 0; i < body.size(); i++) {
          Line line = body.get(i);
          if (i == 0 && !startsLater) {
            lines.add(new Line(marker.append(" " + line.prefix(), "").append(line.content())).indented(lead));
          } else if (line.lazyColumn() >= 0) {
            int own = first >= 0 ? item.getSourceSpans().getFirst().getColumnIndex() : 0;
            lines.add(line.lazyColumn() < own ? line : line.indented(line.lazyColumn() - own));
          } else if (line.content().isEmpty()) {
            lines.add(line);
          } else {
            lines.add(line.indented(lead + hang));
          }
        }
      }
      return lines;
    }

    private List<Line> code(FencedCodeBlock code) {
      String language = language(code.getInfo());
      String literal = TerminalText.sanitize(code.getLiteral());
      var lines = new ArrayList<Line>();
      String header = language;
      if (isMermaid(language)) {
        Optional<String> diagram = MermaidTextRenderer.render(literal);
        if (diagram.isPresent()) {
          String[] steps = diagram.get().split("\n");
          lines.add(new Line(StyledLine.of(steps[0], StyledLine.BOLD + StyledLine.CYAN)));
          for (int i = 1; i < steps.length; i++) lines.add(new Line(StyledLine.of(steps[i], "")));
          return lines;
        }
        header = "mermaid · " + MermaidTextRenderer.diagramType(literal) + "（无法转成文字，以下为源码）";
      }
      lines.add(new Line(StyledLine.of(header.isEmpty() ? "╭─" : "╭─ " + header, StyledLine.DIM)));
      if (!literal.isEmpty()) {
        String body = literal.endsWith("\n") ? literal.substring(0, literal.length() - 1) : literal;
        for (String row : body.split("\n", -1)) {
          lines.add(new Line(StyledLine.of("│", StyledLine.DIM).append(row.isEmpty() ? "" : " " + row, "")));
        }
      }
      if (code.getClosingFenceLength() != null) lines.add(new Line(StyledLine.of("╰─", StyledLine.DIM)));
      return lines;
    }

    private List<Line> table(Node table, int width) {
      var rows = new ArrayList<List<List<StyledLine>>>();
      var aligns = new ArrayList<TableCell.Alignment>();
      int trailing = -1;
      for (Node section = table.getFirstChild(); section != null && trailing < 0; section = section.getNext()) {
        for (Node row = section.getFirstChild(); row != null; row = row.getNext()) {
          // commonmark 会把紧跟表格的普通文字也算作一行，这里把它还给正文。
          if (!row.getSourceSpans().isEmpty() && !(section instanceof TableHead)
              && spanText(row.getSourceSpans().getFirst()).indexOf('|') < 0) {
            trailing = firstLine(row);
            break;
          }
          var cells = new ArrayList<List<StyledLine>>();
          for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext()) {
            if (section instanceof TableHead) aligns.add(((TableCell) cell).getAlignment());
            cells.add(cellLines(cell, section instanceof TableHead ? StyledLine.BOLD : ""));
          }
          rows.add(cells);
        }
      }
      var lines = new ArrayList<Line>();
      if (!rows.isEmpty() && !aligns.isEmpty()) {
        for (StyledLine line : layoutTable(rows, aligns, width)) lines.add(new Line(line));
      }
      if (trailing >= 0) {
        int column = table.getSourceSpans().getFirst().getColumnIndex();
        var rest = new StringBuilder();
        for (int i = trailing; i <= lastLine(table); i++) {
          String raw = source[i];
          rest.append(raw.substring(Math.min(column, raw.length()))).append('\n');
        }
        var nested = new Layout(rest.toString(), color);
        lines.addAll(nested.children(PARSER.parse(rest.toString()), width));
      }
      return lines;
    }

    private List<StyledLine> cellLines(Node cell, String style) {
      var lines = inline(cell, style);
      lines.replaceAll(line -> {
        String plain = line.plain();
        if (plain.indexOf('\t') < 0) return line;
        return StyledLine.of(plain.replace("\t", "    "), style);
      });
      return lines;
    }

    private List<StyledLine> layoutTable(List<List<List<StyledLine>>> rows, List<TableCell.Alignment> aligns,
        int width) {
      int count = aligns.size();
      int[] widths = new int[count];
      for (var row : rows) {
        for (int c = 0; c < count && c < row.size(); c++) {
          for (StyledLine line : row.get(c)) widths[c] = Math.max(widths[c], line.width());
        }
      }
      int total = 0;
      for (int c = 0; c < count; c++) {
        widths[c] = Math.max(1, widths[c]);
        total += widths[c];
      }
      int budget = width - 3 * (count - 1);
      boolean wrapped = total > budget;
      if (wrapped) {
        int minimum = 0;
        for (int w : widths) minimum += Math.min(w, MIN_COLUMN_WIDTH);
        if (minimum > budget) return tableAsList(rows);
        // 找出能放下的统一上限，只压缩最宽的几列。
        int cap = 0;
        for (int w : widths) cap = Math.max(cap, w);
        while (total > budget) {
          cap--;
          total = 0;
          for (int w : widths) total += Math.min(w, cap);
        }
        for (int c = 0; c < count; c++) {
          if (widths[c] > cap) {
            widths[c] = cap;
            if (total < budget) {
              widths[c]++;
              total++;
            }
          }
        }
      }
      var separator = new StringBuilder();
      for (int c = 0; c < count; c++) {
        if (c > 0) separator.append("─┼─");
        separator.append("─".repeat(widths[c]));
      }
      var out = new ArrayList<StyledLine>();
      for (int r = 0; r < rows.size(); r++) {
        if (r == 1 || (r > 1 && wrapped)) out.add(StyledLine.of(separator.toString(), StyledLine.DIM));
        var cells = new ArrayList<List<StyledLine>>();
        int height = 1;
        for (int c = 0; c < count; c++) {
          var cell = new ArrayList<StyledLine>();
          if (c < rows.get(r).size()) {
            for (StyledLine line : rows.get(r).get(c)) cell.addAll(line.wrap(widths[c]));
          }
          height = Math.max(height, cell.size());
          cells.add(cell);
        }
        for (int h = 0; h < height; h++) {
          var line = new StyledLine();
          for (int c = 0; c < count; c++) {
            if (c > 0) line.append(" ", "").append("│", StyledLine.DIM).append(" ", "");
            StyledLine part = h < cells.get(c).size() ? cells.get(c).get(h) : new StyledLine();
            int gap = Math.max(0, widths[c] - part.width());
            int left = aligns.get(c) == TableCell.Alignment.RIGHT ? gap
                : aligns.get(c) == TableCell.Alignment.CENTER ? gap / 2 : 0;
            line.append(" ".repeat(left), "").append(part);
            if (c < count - 1) line.append(" ".repeat(gap - left), "");
          }
          out.add(line.trimEnd());
        }
      }
      return out;
    }

    private List<StyledLine> tableAsList(List<List<List<StyledLine>>> rows) {
      var out = new ArrayList<StyledLine>();
      var header = rows.getFirst();
      if (rows.size() == 1) {
        for (var cell : header) out.add(StyledLine.of("• ", StyledLine.YELLOW).append(join(cell)));
        return out;
      }
      for (int r = 1; r < rows.size(); r++) {
        for (int c = 0; c < header.size(); c++) {
          var line = c == 0 ? StyledLine.of("•", StyledLine.YELLOW).append(" ", "") : StyledLine.of("  ", "");
          line.append(join(header.get(c))).append("：", "");
          if (c < rows.get(r).size()) line.append(join(rows.get(r).get(c)));
          out.add(line);
        }
      }
      return out;
    }

    private static StyledLine join(List<StyledLine> lines) {
      var joined = new StyledLine();
      for (int i = 0; i < lines.size(); i++) {
        if (i > 0) joined.append(" ", "");
        joined.append(lines.get(i));
      }
      return joined;
    }

    private List<StyledLine> inline(Node parent, String style) {
      var lines = new ArrayList<StyledLine>();
      lines.add(new StyledLine());
      inlineChildren(parent, style, lines);
      return lines;
    }

    private void inlineChildren(Node parent, String style, List<StyledLine> lines) {
      for (Node node = parent.getFirstChild(); node != null; node = node.getNext()) {
        // 实体引用可能在解析后才还原出控制字符，所以每个字面量都要再过滤。
        switch (node) {
          case Text text -> text(TerminalText.sanitize(text.getLiteral()), style, lines);
          case SoftLineBreak ignored -> lines.add(new StyledLine());
          case HardLineBreak ignored -> lines.add(new StyledLine());
          case StrongEmphasis strong -> inlineChildren(strong, style + StyledLine.BOLD, lines);
          case Emphasis emphasis -> inlineChildren(emphasis, style + StyledLine.ITALIC, lines);
          case Strikethrough strike -> {
            if (!color) lines.getLast().append("~~", "");
            inlineChildren(strike, style + StyledLine.STRIKE, lines);
            if (!color) lines.getLast().append("~~", "");
          }
          case Code code -> {
            String literal = TerminalText.sanitize(code.getLiteral());
            lines.getLast().append(color ? literal : "`" + literal + "`", style + StyledLine.MAGENTA);
          }
          case HtmlInline html -> {
            String literal = TerminalText.sanitize(html.getLiteral());
            if (BREAK_TAG.matcher(literal).matches() && parent instanceof TableCell) lines.add(new StyledLine());
            else literal(literal, style, lines);
          }
          case Link link -> link(link, style, lines);
          case Image image -> {
            lines.getLast().append("[图片] ", style + StyledLine.DIM);
            inlineChildren(image, style, lines);
            target(image.getDestination(), style, lines);
          }
          default -> inlineChildren(node, style, lines);
        }
      }
    }

    private void link(Link link, String style, List<StyledLine> lines) {
      String destination = TerminalText.sanitize(link.getDestination());
      String label = join(inline(link, "")).plain();
      inlineChildren(link, style + StyledLine.BLUE + StyledLine.UNDERLINE, lines);
      boolean same = destination.isEmpty() || destination.equals(label)
          || destination.equals("http://" + label) || destination.equals("mailto:" + label);
      if (!same) target(destination, style, lines);
    }

    private void target(String destination, String style, List<StyledLine> lines) {
      String clean = TerminalText.sanitize(destination);
      if (!clean.isEmpty()) lines.getLast().append(" (" + clean + ")", style + StyledLine.DIM);
    }

    private void text(String text, String style, List<StyledLine> lines) {
      if (!text.contains("**")) {
        literal(text, style, lines);
        return;
      }
      Matcher m = LOOSE_BOLD.matcher(text);
      int at = 0;
      while (m.find()) {
        literal(text.substring(at, m.start()), style, lines);
        literal(m.group(1), style + StyledLine.BOLD, lines);
        at = m.end();
      }
      literal(text.substring(at), style, lines);
    }

    private void literal(String text, String style, List<StyledLine> lines) {
      String[] parts = text.split("\n", -1);
      for (int i = 0; i < parts.length; i++) {
        if (i > 0) lines.add(new StyledLine());
        lines.getLast().append(parts[i], style);
      }
    }

    private String spanText(SourceSpan span) {
      String raw = source[span.getLineIndex()];
      int start = Math.min(raw.length(), span.getColumnIndex());
      return raw.substring(start, Math.min(raw.length(), start + span.getLength()));
    }
  }

  private static int columns(String raw, int from, int to) {
    int columns = 0;
    for (int i = from; i < to; i++) columns += raw.charAt(i) == '\t' ? 4 - (columns % 4) : 1;
    return columns;
  }

  private static int firstLine(Node node) {
    return node.getSourceSpans().isEmpty() ? -1 : node.getSourceSpans().getFirst().getLineIndex();
  }

  private static int lastLine(Node node) {
    return node.getSourceSpans().isEmpty() ? -1 : node.getSourceSpans().getLast().getLineIndex();
  }

  private static int firstBodyLine(Node item) {
    for (Node child = item.getFirstChild(); child != null; child = child.getNext()) {
      if (firstLine(child) >= 0) return firstLine(child);
    }
    return -1;
  }
}
