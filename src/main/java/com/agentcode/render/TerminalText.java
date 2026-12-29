package com.agentcode.render;

import java.util.regex.Pattern;

/**
 * 终端文本的显示宽度计算和控制字符过滤。
 *
 * <p>宽度规则与 TUI 原有实现一致，{@code tui.Ansi} 委托到这里，保证排版和折行口径相同。
 */
public final class TerminalText {
  private static final Pattern STYLE = Pattern.compile("\033\\[[0-9;]*[a-zA-Z]");

  private TerminalText() {
  }

  /** 去掉本包和 TUI 生成的 SGR 样式序列。 */
  public static String stripStyles(String input) {
    return input.indexOf('\033') < 0 ? input : STYLE.matcher(input).replaceAll("");
  }

  public static int charWidth(int codePoint) {
    if (isZeroWidthCodePoint(codePoint)) {
      return 0;
    }
    if (codePoint >= 0x1100 && (codePoint <= 0x115f || codePoint == 0x2329
        || codePoint == 0x232a
        || (codePoint >= 0x2e80 && codePoint <= 0xa4cf && codePoint != 0x303f)
        || (codePoint >= 0xac00 && codePoint <= 0xd7a3)
        || (codePoint >= 0xf900 && codePoint <= 0xfaff)
        || (codePoint >= 0xfe10 && codePoint <= 0xfe19)
        || (codePoint >= 0xfe30 && codePoint <= 0xfe6f)
        || (codePoint >= 0xff00 && codePoint <= 0xff60)
        || (codePoint >= 0xffe0 && codePoint <= 0xffe6)
        || (codePoint >= 0x1f300 && codePoint <= 0x1faf6)
        || (codePoint >= 0x20000 && codePoint <= 0x3fffd))) {
      return 2;
    }
    return 1;
  }

  private static boolean isZeroWidthCodePoint(int codePoint) {
    int type = Character.getType(codePoint);
    if (type == Character.NON_SPACING_MARK
        || type == Character.COMBINING_SPACING_MARK
        || type == Character.ENCLOSING_MARK
        || type == Character.FORMAT) {
      return true;
    }
    return codePoint == 0x200D
        || codePoint == 0xFE0E
        || codePoint == 0xFE0F
        || codePoint == 0x20E3
        || (codePoint >= 0x1F3FB && codePoint <= 0x1F3FF);
  }

  public static int displayWidth(String input) {
    return plainWidth(stripStyles(input));
  }

  static int plainWidth(String plain) {
    int width = 0;
    for (int i = 0; i < plain.length(); ) {
      int cp = plain.codePointAt(i);
      width += charWidth(cp);
      i += Character.charCount(cp);
    }
    return width;
  }

  /**
   * 剔除输入中的转义序列和控制字符，只保留换行和制表符。
   * 双向文字覆盖符会让显示顺序与实际内容不一致，一并剔除。
   */
  public static String sanitize(String input) {
    if (input == null) return "";
    StringBuilder out = null;
    int length = input.length();
    for (int i = 0; i < length; i++) {
      char c = input.charAt(i);
      if (!isUnsafe(c)) {
        if (out != null) out.append(c);
        continue;
      }
      if (out == null) {
        out = new StringBuilder(length);
        out.append(input, 0, i);
      }
      if (c == '\033') i = skipEscape(input, i);
    }
    return out == null ? input : out.toString();
  }

  private static boolean isUnsafe(char c) {
    if (c == '\n' || c == '\t') return false;
    return c < 0x20 || (c >= 0x7f && c <= 0x9f)
        || (c >= 0x202a && c <= 0x202e) || (c >= 0x2066 && c <= 0x2069);
  }

  /** 返回完整转义序列的最后一个下标；序列不完整时只丢弃 ESC 本身。 */
  private static int skipEscape(String input, int start) {
    int length = input.length();
    if (start + 1 >= length) return start;
    char next = input.charAt(start + 1);
    if (next == '[') {
      for (int i = start + 2; i < length; i++) {
        char c = input.charAt(i);
        if (c >= 0x40 && c <= 0x7e) return i;
        if (c < 0x20 || c > 0x3f) return start;
      }
      return start;
    }
    if (next == ']' || next == 'P' || next == '_' || next == '^') {
      for (int i = start + 2; i < length; i++) {
        char c = input.charAt(i);
        if (c == '\007') return i;
        if (c == '\033') return i + 1 < length && input.charAt(i + 1) == '\\' ? i + 1 : start;
        if (c == '\n') return start;
      }
    }
    return start;
  }
}
