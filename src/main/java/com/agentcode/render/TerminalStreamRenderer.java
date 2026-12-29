package com.agentcode.render;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 流式 Markdown 的增量排版。输入任意切分的片段，返回此刻可以输出的完整行。
 *
 * <p>表格和 Mermaid 围栏收齐后才输出，其余内容逐行输出。
 * 当前段落或列表的原文会保留下来一起排版，使嵌套层级与整体排版一致。
 * 调用方在输出其他内容或本轮结束前必须调用 {@link #flush()}。本类不是线程安全的。
 */
public final class TerminalStreamRenderer {
  /** 超过这个长度后在安全位置另起一段，避免长回答反复解析。 */
  private static final int SEGMENT_LIMIT = 8_000;

  private static final Pattern CONTAINER = Pattern.compile("^(?:\\s*>|\\s*(?:[-*+]|\\d{1,9}[.)])\\s+)*\\s*");
  private static final Pattern FENCE = Pattern.compile("(`{3,}|~{3,})(.*)");
  private static final Pattern DELIMITER = Pattern.compile("\\|?\\s*:?-+:?\\s*(?:\\|\\s*:?-+:?\\s*)*\\|?");

  private enum Mode { TEXT, CANDIDATE, TABLE, CODE, MERMAID }

  private final int width;
  private final boolean color;
  private final StringBuilder partial = new StringBuilder();
  private final StringBuilder segment = new StringBuilder();
  private final List<String> held = new ArrayList<>();
  private Mode mode = Mode.TEXT;
  private int emitted;
  private int blanks;
  private boolean active;
  private char fenceChar;
  private int fenceLength;
  private int fenceIndent;
  private boolean fenceQuoted;
  private boolean directCode;

  public TerminalStreamRenderer(int width, boolean color) {
    this.width = width > 0 ? width : TerminalMarkdownRenderer.DEFAULT_WIDTH;
    this.color = color;
  }

  /** 自上次冲刷以来是否收到过内容。 */
  public boolean isActive() {
    return active;
  }

  public String append(String delta) {
    if (delta == null || delta.isEmpty()) return "";
    active = true;
    partial.append(delta);
    var out = new StringBuilder();
    int start = 0;
    int end;
    while ((end = partial.indexOf("\n", start)) >= 0) {
      accept(TerminalText.sanitize(partial.substring(start, end)), out);
      start = end + 1;
    }
    partial.delete(0, start);
    return out.toString();
  }

  /** 输出全部缓冲并复位。最后一行没有换行时，输出也不带换行。 */
  public String flush() {
    var out = new StringBuilder();
    String rest = TerminalText.sanitize(partial.toString());
    partial.setLength(0);
    if (!rest.isEmpty()) accept(rest, out);
    release(out);
    resetSegment();
    mode = Mode.TEXT;
    blanks = 0;
    active = false;
    directCode = false;
    if (!rest.isEmpty() && !out.isEmpty() && out.charAt(out.length() - 1) == '\n') {
      out.setLength(out.length() - 1);
    }
    return out.toString();
  }

  private void accept(String line, StringBuilder out) {
    switch (mode) {
      case CODE -> {
        boolean closes = isClosing(line);
        if (directCode) {
          out.append(closes ? TerminalMarkdownRenderer.codeFooter(color)
              : TerminalMarkdownRenderer.codeLine(stripIndent(line), color)).append('\n');
        } else {
          commit(line, out);
        }
        if (closes) {
          mode = Mode.TEXT;
          directCode = false;
        }
        return;
      }
      case MERMAID -> {
        held.add(line);
        if (isClosing(line)) {
          release(out);
          mode = Mode.TEXT;
        }
        return;
      }
      case CANDIDATE -> {
        String body = stripContainer(line);
        if (body.indexOf('|') >= 0 && DELIMITER.matcher(body).matches()) {
          held.add(line);
          mode = Mode.TABLE;
          return;
        }
        release(out);
        mode = Mode.TEXT;
      }
      case TABLE -> {
        if (line.indexOf('|') >= 0 && !line.isBlank() && openingFence(line) == null) {
          held.add(line);
          return;
        }
        release(out);
        mode = Mode.TEXT;
      }
      default -> {
      }
    }

    if (line.isBlank()) {
      out.append('\n');
      blanks++;
      return;
    }
    boolean topLevel = !Character.isWhitespace(line.charAt(0));
    if (topLevel && (blanks > 0 || (segment.length() > SEGMENT_LIMIT && !line.startsWith(">")))) {
      resetSegment();
    }
    Matcher fence = openingFence(line);
    if (fence != null) {
      fenceChar = fence.group(1).charAt(0);
      fenceLength = fence.group(1).length();
      String prefix = line.substring(0, containerLength(line));
      fenceQuoted = prefix.indexOf('>') >= 0;
      String language = TerminalMarkdownRenderer.language(fence.group(2));
      fenceIndent = prefix.length();
      if (TerminalMarkdownRenderer.isMermaid(language)) {
        held.add(line);
        mode = Mode.MERMAID;
        return;
      }
      mode = Mode.CODE;
      // 顶层代码块不需要上下文，直接逐行输出；有缩进时可能属于上面的列表。
      if (prefix.isEmpty() || (segment.isEmpty() && prefix.isBlank() && prefix.length() <= 3)) {
        resetSegment();
        directCode = true;
        out.append(TerminalMarkdownRenderer.codeHeader(language, color)).append('\n');
        return;
      }
      commit(line, out);
      return;
    }
    if (line.indexOf('|') >= 0) {
      held.add(line);
      mode = Mode.CANDIDATE;
      return;
    }
    commit(line, out);
  }

  private void release(StringBuilder out) {
    if (held.isEmpty()) return;
    for (String line : held) addToSegment(line);
    held.clear();
    emitNew(out);
  }

  private void commit(String line, StringBuilder out) {
    addToSegment(line);
    emitNew(out);
  }

  private void addToSegment(String line) {
    if (!segment.isEmpty()) segment.append("\n".repeat(blanks));
    blanks = 0;
    segment.append(line).append('\n');
  }

  private void emitNew(StringBuilder out) {
    String source = segment.toString();
    List<String> lines;
    try {
      lines = TerminalMarkdownRenderer.renderLines(source, width, color);
    } catch (RuntimeException | StackOverflowError error) {
      lines = List.of(source.substring(0, source.length() - 1).split("\n", -1));
    }
    for (int i = emitted; i < lines.size(); i++) out.append(lines.get(i)).append('\n');
    emitted = Math.max(emitted, lines.size());
  }

  private void resetSegment() {
    segment.setLength(0);
    emitted = 0;
  }

  private static int containerLength(String line) {
    Matcher m = CONTAINER.matcher(line);
    return m.lookingAt() ? m.end() : 0;
  }

  private static String stripContainer(String line) {
    return line.substring(containerLength(line)).strip();
  }

  private static Matcher openingFence(String line) {
    if (!line.contains("```") && !line.contains("~~~")) return null;
    Matcher m = FENCE.matcher(line.substring(containerLength(line)));
    if (!m.matches()) return null;
    if (m.group(1).charAt(0) == '`' && m.group(2).indexOf('`') >= 0) return null;
    return m;
  }

  private boolean isClosing(String line) {
    String body = line.strip();
    if (fenceQuoted) body = body.replaceFirst("^(?:>\\s*)+", "");
    int count = 0;
    while (count < body.length() && body.charAt(count) == fenceChar) count++;
    return count >= fenceLength && count == body.length();
  }

  private String stripIndent(String line) {
    int i = 0;
    while (i < fenceIndent && i < line.length() && line.charAt(i) == ' ') i++;
    return line.substring(i);
  }
}
