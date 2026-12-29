package com.agentcode.render;

import java.util.ArrayList;
import java.util.List;

/**
 * 带样式的单行文本。排版阶段保留片段，输出时每段自行复位，
 * 这样嵌套样式、单元格折行和 TUI 的二次折行都不会串色。
 */
final class StyledLine {
  static final String RESET = "\033[0m";
  static final String BOLD = "\033[1m";
  static final String DIM = "\033[2m";
  static final String ITALIC = "\033[3m";
  static final String UNDERLINE = "\033[4m";
  static final String STRIKE = "\033[9m";
  static final String GREEN = "\033[32m";
  static final String YELLOW = "\033[33m";
  static final String MAGENTA = "\033[35m";
  static final String CYAN = "\033[36m";
  static final String BLUE = "\033[38;5;117m";

  private record Span(String text, String style) {
  }

  private final List<Span> spans = new ArrayList<>();
  private int width;

  static StyledLine of(String text, String style) {
    return new StyledLine().append(text, style);
  }

  StyledLine append(String text, String style) {
    if (text.isEmpty()) return this;
    if (!spans.isEmpty() && spans.getLast().style().equals(style)) {
      spans.set(spans.size() - 1, new Span(spans.getLast().text() + text, style));
    } else {
      spans.add(new Span(text, style));
    }
    width += TerminalText.plainWidth(text);
    return this;
  }

  StyledLine append(StyledLine other) {
    for (Span span : other.spans) append(span.text(), span.style());
    return this;
  }

  StyledLine withStyle(String style) {
    var result = new StyledLine();
    for (Span span : spans) result.append(span.text(), style + span.style());
    return result;
  }

  StyledLine trimEnd() {
    while (!spans.isEmpty()) {
      Span last = spans.getLast();
      String kept = last.text().stripTrailing();
      width -= TerminalText.plainWidth(last.text().substring(kept.length()));
      if (!kept.isEmpty()) {
        spans.set(spans.size() - 1, new Span(kept, last.style()));
        break;
      }
      spans.removeLast();
    }
    return this;
  }

  int width() {
    return width;
  }

  boolean isEmpty() {
    return spans.isEmpty();
  }

  String plain() {
    var sb = new StringBuilder();
    for (Span span : spans) sb.append(span.text());
    return sb.toString();
  }

  String encode(boolean color) {
    if (!color) return plain();
    var sb = new StringBuilder();
    for (Span span : spans) {
      if (span.style().isEmpty()) sb.append(span.text());
      else sb.append(span.style()).append(span.text()).append(RESET);
    }
    return sb.toString();
  }

  /** 按显示宽度折行，优先在空格处断开，过长的词按字符断开。 */
  List<StyledLine> wrap(int limit) {
    if (width <= limit) return List.of(this);
    int max = Math.max(2, limit);
    var points = new ArrayList<Integer>();
    var styles = new ArrayList<String>();
    for (Span span : spans) {
      span.text().codePoints().forEach(cp -> {
        points.add(cp);
        styles.add(span.style());
      });
    }
    var lines = new ArrayList<StyledLine>();
    int start = 0;
    while (start < points.size()) {
      int end = start;
      int used = 0;
      int lastBreak = -1;
      while (end < points.size()) {
        int cp = points.get(end);
        int w = TerminalText.charWidth(cp);
        if (used + w > max && end > start) break;
        if (cp == ' ' && end > start) lastBreak = end;
        else if (w == 2 && end > start) lastBreak = end;
        used += w;
        end++;
        if (w == 2) lastBreak = end;
      }
      int next = end;
      if (end < points.size()) {
        if (points.get(end) == ' ') {
          next = end + 1;
        } else if (lastBreak > start && lastBreak < end && TerminalText.charWidth(points.get(end)) < 2) {
          end = lastBreak;
          next = points.get(end) == ' ' ? end + 1 : end;
        }
      }
      var line = new StyledLine();
      for (int i = start; i < end; i++) line.append(Character.toString(points.get(i)), styles.get(i));
      lines.add(line);
      start = next;
      while (start < points.size() && points.get(start) == ' ') start++;
    }
    return lines;
  }
}
