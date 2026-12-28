package com.agentcode.mode;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanConfirmNotesTest {
  @Test
  void sharedNoteMatchesCurrentConfirmRules() throws Exception {
    String text = PlanConfirmNotes.text();
    assertTrue(text.contains("本轮结束后集中审查 Diff"));
    assertTrue(text.contains("本轮结束不强制审查 Diff"));
    assertFalse(text.contains("先问路径"));

    String web = Files.readString(Path.of("src/main/resources/web/app.js"));
    assertTrue(web.contains(text));
    assertTrue(web.contains("mergeProcessMessages"));
    assertTrue(web.contains("role==='tool'"));
    assertFalse(web.contains("Agent 正在执行':`查看执行过程"));
  }
}
