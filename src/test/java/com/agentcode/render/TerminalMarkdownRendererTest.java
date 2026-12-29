package com.agentcode.render;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalMarkdownRendererTest {

  private static String plain(String text) {
    return TerminalMarkdownRenderer.render(text, 80, false);
  }

  private static String colored(String text) {
    return TerminalMarkdownRenderer.render(text, 80, true);
  }

  @Test
  void emptyInputKeepsOldContract() {
    assertEquals("", plain(null));
    assertEquals("  ", plain("  "));
  }

  @Test
  void plainCommandOutputIsUnchanged() {
    List<String> samples = List.of(
        "workspace=/tmp/my_project\nsession=abc\nctx=12 est tokens, level=ok",
        "/rename <name>        Rename current session metadata\n/ls [path]            List local files",
        "Usage: /todo [list|active] | /todo add <content>",
        "Usage: /patch <path>::<search>::<replace>[::<search>::<replace>...]",
        "Group [groupId=1] active\n  [x] 1: done\n  [>] 2: doing\n--- 1 group(s), 2 todo(s)",
        "server [ok] http tools=2\n  a, b\n\n\n    deeply indented\n      more",
        "<div>\ninside\n</div>",
        "[note]: something",
        "read_file: reads ~10 files, about ~20 lines, *.java and snake_case_name",
        "see https://example.com/a?b=1 and me@example.com",
        "3. third\n5. fifth",
        "(Interrupted)");
    for (String sample : samples) {
      assertEquals(sample, plain(sample), sample);
    }
  }

  @Test
  void lazyContinuationKeepsOriginalIndent() {
    assertEquals("当前模式：ask\n  plan  /mode plan\n• ask  /mode ask\n  edit  /mode edit\n也可用 /plan",
        plain("当前模式：ask\n  plan  /mode plan\n* ask  /mode ask\n  edit  /mode edit\n也可用 /plan"));
  }

  @Test
  void nestedListsKeepHierarchy() {
    assertEquals("• one\n  • two\n    • three\n  • four\n• five",
        plain("- one\n  - two\n    - three\n  - four\n- five"));
    assertEquals("• one\n    • two", plain("- one\n    - two"));
    assertEquals("1. step\n   • detail\n2. next", plain("1. step\n   - detail\n2. next"));
  }

  @Test
  void taskListShowsState() {
    assertEquals("☑ done\n☐ todo", plain("- [x] done\n- [ ] todo"));
  }

  @Test
  void headingsAndInlineStyles() {
    assertEquals("Title\nSub\nDeep", plain("# Title\n## Sub\n#### Deep"));
    assertNotEquals(colored("# A"), colored("## A"));
    assertNotEquals(colored("## A"), colored("### A"));
    assertTrue(colored("**b**").contains("\033[1m"));
    assertTrue(colored("*i*").contains("\033[3m"));
    assertTrue(colored("~~s~~").contains("\033[9m"));
    assertEquals("b i", plain("**b** *i*"));
    assertEquals("这是“重点”内容", plain("这是**“重点”**内容"));
  }

  @Test
  void linksShowTextAndTarget() {
    assertEquals("文档 (https://example.com)", plain("[文档](https://example.com)"));
    assertEquals("https://example.com", plain("<https://example.com>"));
    assertEquals("www.example.com", plain("www.example.com"));
    assertEquals("[图片] 示意 (a.png)", plain("![示意](a.png)"));
  }

  @Test
  void codeBlockShowsLanguage() {
    String out = plain("```java\nint a = 1;\n  // **raw**\n```");
    assertTrue(out.lines().findFirst().orElseThrow().contains("java"), out);
    assertTrue(out.contains("│   // **raw**"), out);
    assertFalse(out.contains("```"), out);
  }

  @Test
  void quoteAndRule() {
    assertEquals("│ quoted\n│ more", plain("> quoted\n> more"));
    assertTrue(plain("a\n\n---\n\nb").contains("───"));
  }

  @Test
  void chineseTableAligns() {
    String out = plain("| 名称 | 说明 |\n|---|---|\n| ab | 中文内容 |\n| 中文名 | x |");
    List<String> lines = out.lines().toList();
    assertEquals(4, lines.size(), out);
    int column = -1;
    for (String line : lines) {
      int at = Math.max(line.indexOf('│'), line.indexOf('┼'));
      int width = TerminalText.displayWidth(line.substring(0, at));
      if (column < 0) column = width;
      assertEquals(column, width, out);
    }
  }

  @Test
  void wideTableWrapsInsideCells() {
    String table = "| id | 描述 |\n|---|---|\n| 1 | " + "很长的描述文字".repeat(8) + " |\n| 2 | short |";
    String out = TerminalMarkdownRenderer.render(table, 30, false);
    assertTrue(out.contains("│"), out);
    assertTrue(out.lines().count() > 4, out);
    out.lines().forEach(line -> assertTrue(TerminalText.displayWidth(line) <= 30, line));
    assertEquals(8 * 7, out.chars().filter(c -> "很长的描述文字".indexOf(c) >= 0).count() - 2, out);
  }

  @Test
  void tooNarrowTableBecomesList() {
    String table = "| alpha | beta | gamma |\n|---|---|---|\n| aaaaaaaa | bbbbbbbb | cccccccc |\n| dddddddd | eeeeeeee | ffffffff |";
    String out = TerminalMarkdownRenderer.render(table, 20, false);
    assertTrue(out.contains("alpha：aaaaaaaa"), out);
    assertTrue(out.contains("gamma：ffffffff"), out);
    assertFalse(out.contains("┼"), out);
  }

  @Test
  void textAfterTableIsNotSwallowed() {
    String out = plain("| a | b |\n|---|---|\n| 1 | 2 |\n未知路径：");
    assertEquals("未知路径：", out.lines().toList().getLast());
  }

  @Test
  void mermaidIsConvertedOrShownWithType() {
    String ok = plain("```mermaid\nsequenceDiagram\n  participant U as 用户\n  participant R as 运行时\n  U->>R: 开始本轮\n```");
    assertTrue(ok.contains("时序图"), ok);
    assertTrue(ok.contains("用户 → 运行时：开始本轮"), ok);
    String bad = plain("```mermaid\nclassDiagram\n  Animal <|-- Duck\n```");
    assertTrue(bad.lines().findFirst().orElseThrow().contains("classDiagram"), bad);
    assertTrue(bad.contains("Animal <|-- Duck"), bad);
  }

  @Test
  void controlCharactersAreRemoved() {
    String evil = "a\033[2Jb\033]0;title\007c\u009bd\re\007f &#27;[31m `x\033[1my` [l](u&#x1b;v)\n\n```\n\033[5mz\n```";
    String out = plain(evil);
    assertTrue(out.startsWith("abcdef"), out);
    out.codePoints().forEach(cp -> assertTrue(cp == '\n' || cp == '\t' || !Character.isISOControl(cp), out));
    String styled = TerminalText.stripStyles(colored(evil));
    assertFalse(styled.contains("\033"));
  }

  @Test
  void stylesDoNotLeakAcrossLines() {
    String out = colored("**bold\nacross** and *it*");
    for (String line : out.split("\n")) {
      assertTrue(line.endsWith("\033[0m") || line.lastIndexOf('\033') == line.lastIndexOf("\033[0m"), line);
    }
  }
}
