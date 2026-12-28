package com.agentcode.mode;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TurnIntentClassifierTest {
  @Test
  void evaluationQuestionsAreAnswerTurns() {
    assertEquals(TurnIntent.ANSWER, TurnIntentClassifier.classify(
        "这个项目从用户体验看还有没有要优化的地方"));
    assertEquals(TurnIntent.ANSWER, TurnIntentClassifier.classify("还有没有要优化的地方"));
    assertEquals(TurnIntent.ANSWER, TurnIntentClassifier.classify("这样设计是否合理"));
    assertEquals(TurnIntent.ANSWER, TurnIntentClassifier.classify("这段流程怎么走"));
    assertEquals(TurnIntent.ANSWER, TurnIntentClassifier.classify("帮我看看问题在哪"));
    assertEquals(TurnIntent.ANSWER, TurnIntentClassifier.classify("有没有要改的地方"));
  }

  @Test
  void explicitModifyRequestsAreWorkTurns() {
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("优化"));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("把过期提示改掉"));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("按这个方案实现"));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("帮我看看这个 bug 并修好"));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("帮我看看这个文件并改一下"));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("把这段改合理"));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("帮我改这个文件"));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("搭一个项目"));
  }

  @Test
  void blankOrUnknownTextDefaultsToWork() {
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify(""));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify("   "));
    assertEquals(TurnIntent.WORK, TurnIntentClassifier.classify(null));
  }
}
