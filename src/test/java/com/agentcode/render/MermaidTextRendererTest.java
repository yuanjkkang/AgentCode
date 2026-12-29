package com.agentcode.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MermaidTextRendererTest {

  private static String render(String source) {
    return MermaidTextRenderer.render(source).orElseThrow(() -> new AssertionError(source));
  }

  private static void has(String out, String expected) {
    assertTrue(out.contains(expected), expected + " not in:\n" + out);
  }

  @Test
  void flowchartNodesEdgesAndLabels() {
    String out = render("""
        flowchart TD
          %% comment
          start[runTurn 开始] --> kind{模型返回}
          kind -->|工具调用| batch("执行(批次)")
          kind -- 最终文本 --> fin([结束])
          batch -.-> fin --> done((完成))
          style start fill:#f9f
          classDef hot fill:#f00
          click start "https://example.com"
        """);
    has(out, "流程图");
    has(out, "runTurn 开始 → 模型返回");
    has(out, "模型返回 → 执行(批次)（工具调用）");
    has(out, "模型返回 → 结束（最终文本）");
    has(out, "执行(批次) ⇢ 结束");
    has(out, "结束 → 完成");
    assertTrue(!out.contains("example.com"));
  }

  @Test
  void flowchartWithoutSpaces() {
    String out = render("graph TD\nA[开始]-->B{判断}\nB--否-->D\nB-- 是 -->C\nC-.也许.->D\nD==>E");
    has(out, "开始 → 判断");
    has(out, "判断 → D（否）");
    has(out, "判断 → C（是）");
    has(out, "C ⇢ D（也许）");
    has(out, "D ⇒ E");
  }

  @Test
  void flowchartSubgraphsAndLaterLabels() {
    String out = render("""
        graph LR;
          A --> B;
          subgraph S [后端]
            A[服务]
            C & D --> E
          end
          B[前端]
        """);
    has(out, "后端");
    has(out, "服务 → 前端");
    has(out, "C → E");
    has(out, "D → E");
  }

  @Test
  void sequenceBlocksAndNotes() {
    String out = render("""
        sequenceDiagram
          autonumber
          participant U as 用户
          actor R as 运行时
          U->>+R: 开始本轮
          Note over U,R: 准备
          alt 成功
            R-->>-U: 结果
          else 失败
            loop 三次
              R->>R: 重试
            end
          end
          opt 可选
            U->>R: 继续
          end
          par 并行
            U->>R: 一
          and 另一路
            U->>R: 二
          end
        """);
    has(out, "[时序图]");
    has(out, "\n  1. 用户 → 运行时：开始本轮");
    has(out, "准备");
    has(out, "条件：成功");
    has(out, "\n    2. 运行时 → 用户：结果");
    has(out, "否则：失败");
    has(out, "循环：三次");
    has(out, "可选：可选");
    has(out, "并行：并行");
    has(out, "另一路");
  }

  @Test
  void unknownStructuresReturnEmpty() {
    for (String source : new String[] {
        "", "pie\n \"a\": 1", "flowchart TD\n A[unclosed --> B", "flowchart TD\n A --> ",
        "sequenceDiagram\n A->>B: x\n critical boom\n end", "sequenceDiagram\n loop x\n A->>B: y",
        "sequenceDiagram\n end", "flowchart TD\n subgraph x\n A-->B"}) {
      assertTrue(MermaidTextRenderer.render(source).isEmpty(), source);
    }
    assertEquals("stateDiagram-v2", MermaidTextRenderer.diagramType("%% c\nstateDiagram-v2\n [*] --> A"));
  }
}
