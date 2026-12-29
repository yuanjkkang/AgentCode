package com.agentcode.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalStreamRendererTest {

  private static String streamAll(String text) {
    var renderer = new TerminalStreamRenderer(60, true);
    var out = new StringBuilder();
    for (int i = 0; i < text.length(); i += 3) {
      out.append(renderer.append(text.substring(i, Math.min(text.length(), i + 3))));
    }
    return out.append(renderer.flush()).toString();
  }

  @Test
  void buffersUntilLineEnd() {
    var renderer = new TerminalStreamRenderer(60, false);
    assertEquals("", renderer.append("**he"));
    assertEquals("hello\n", renderer.append("llo**\nwor"));
    assertEquals("world", renderer.append("ld") + renderer.flush());
    assertEquals("", renderer.flush());
  }

  @Test
  void holdsTableUntilBlockEnds() {
    var renderer = new TerminalStreamRenderer(60, false);
    assertEquals("", renderer.append("| a | b |\n|---|---|\n| 1 | 2 |\n"));
    String out = renderer.append("\n");
    assertTrue(out.contains("┼"), out);
    assertTrue(out.endsWith("\n\n"), out);
  }

  @Test
  void releasesPipeLineThatIsNotATable() {
    var renderer = new TerminalStreamRenderer(60, false);
    assertEquals("", renderer.append("a | b\n"));
    assertEquals("a | b\nnext\n", renderer.append("next\n"));
  }

  @Test
  void codeStreamsLineByLine() {
    var renderer = new TerminalStreamRenderer(60, false);
    assertTrue(renderer.append("```py\n").contains("py"));
    assertEquals("│ # not heading\n", renderer.append("# not heading\n"));
    assertEquals("│ | x | y |\n", renderer.append("| x | y |\n"));
    renderer.append("```\n");
    assertEquals("• after\n", renderer.append("- after\n"));
  }

  @Test
  void mermaidWaitsForClosingFence() {
    var renderer = new TerminalStreamRenderer(60, false);
    assertEquals("", renderer.append("```mermaid\nsequenceDiagram\nA->>B: hi\n"));
    assertTrue(renderer.append("```\n").contains("A → B：hi"));
  }

  @Test
  void flushReleasesOpenBlocksAndResets() {
    var renderer = new TerminalStreamRenderer(60, false);
    renderer.append("```mermaid\nflowchart TD\nA-->B\n");
    assertTrue(renderer.flush().contains("A → B"));
    renderer.append("```js\n");
    renderer.flush();
    assertEquals("• x\n", renderer.append("- x\n"));
  }

  @Test
  void streamedOutputMatchesFullRender() {
    String doc = """
        # 标题

        第一行
        第二行

        - one
          - two
            - three
          continued
        - [x] done

        1. step
           ```sh
           echo hi
           ```
        2. next

        | 名称 | 值 |
        |---|--:|
        | 甲 | 10 |

        > quote
        > more

        ```mermaid
        graph TD
        A-->B
        ```
        tail""";
    assertEquals(TerminalMarkdownRenderer.render(doc, 60, true), streamAll(doc));
  }
}
