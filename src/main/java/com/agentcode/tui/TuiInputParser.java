package com.agentcode.tui;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.jline.terminal.Terminal;
import org.jline.utils.NonBlockingReader;

/** 解析终端转义序列和鼠标事件。 */
final class TuiInputParser {

  private TuiInputParser() {}

  static boolean isCompleteEscapeSequence(CharSequence seq) {
    int len = seq.length();
    if (len <= 1) return false;
    if (seq.charAt(1) == 'O') return len >= 3;
    if (seq.charAt(1) != '[') return true;
    if (len < 3) return false;
    char last = seq.charAt(len - 1);
    if (seq.charAt(2) == '<') {
      return last == 'M' || last == 'm';
    }
    if (Character.isDigit(seq.charAt(2))) {
      return last == 'M'
          || last == 'm'
          || last == '~'
          || (last >= '@' && last <= '~' && !Character.isDigit(last) && last != ';');
    }
    if (seq.charAt(2) == 'M') return len >= 6;
    return (last >= '@' && last <= '~');
  }

  static String readEscapeSequence(int first, Terminal terminal) throws IOException {
    var seq = new StringBuilder();
    seq.append((char) first);
    NonBlockingReader reader = terminal.reader();
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(40);
    boolean extendedForMouse = false;

    while (!isCompleteEscapeSequence(seq)) {
      if (!extendedForMouse && isIncompleteMouseSequence(seq)) {
        deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);
        extendedForMouse = true;
      }
      long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
      if (remaining <= 0) break;
      int next = reader.read(remaining);
      if (next == NonBlockingReader.READ_EXPIRED || next < 0) break;
      seq.append((char) next);
    }
    return seq.toString();
  }

  /** 仍缺少结束字节的 SGR、urxvt 或 X10 鼠标报告。 */
  private static boolean isIncompleteMouseSequence(CharSequence seq) {
    int len = seq.length();
    if (len < 3 || seq.charAt(1) != '[') return false;
    char kind = seq.charAt(2);
    if (kind == '<') {
      char last = seq.charAt(len - 1);
      return last != 'M' && last != 'm';
    }
    if (kind == 'M') return len < 6;
    return Character.isDigit(kind) && !isCompleteEscapeSequence(seq);
  }

  /**
   * 解析 SGR 或 X10 鼠标滚轮事件。
   * 返回滚动量（正数向下，负数向上）；不是滚轮事件时返回 null。
   */
  static Integer parseMouseScroll(String seq) {
    if (seq.length() == 6 && seq.charAt(1) == '[' && seq.charAt(2) == 'M') {
      return parseX10Mouse(seq);
    }
    if (seq.length() > 3 && seq.charAt(2) == '<') {
      return parseSgrMouse(seq);
    }
    if (seq.length() > 3 && Character.isDigit(seq.charAt(2))) {
      return parseUrxvtMouse(seq);
    }
    return null;
  }

  private static Integer parseSgrMouse(String seq) {
    try {
      String inner = seq.substring(3, seq.length() - 1);
      String[] parts = inner.split(";");
      if (parts.length != 3) return null;
      int btn = Integer.parseInt(parts[0]);
      if ((btn & 0x40) != 0) {
        return (btn & 0x01) == 0 ? -3 : 3;
      }
    } catch (Exception ignored) {
    }
    return null;
  }

  private static Integer parseX10Mouse(String seq) {
    try {
      int btn = seq.charAt(3) - 0x20;
      if ((btn & 0x40) != 0) {
        return (btn & 0x01) == 0 ? -3 : 3;
      }
    } catch (Exception ignored) {
    }
    return null;
  }

  private static Integer parseUrxvtMouse(String seq) {
    try {
      String inner = seq.substring(2, seq.length() - 1);
      String[] parts = inner.split(";");
      if (parts.length != 3) return null;
      int btn = Integer.parseInt(parts[0]);
      if ((btn & 0x40) != 0) {
        return (btn & 0x01) == 0 ? -3 : 3;
      }
    } catch (Exception ignored) {
    }
    return null;
  }
}
