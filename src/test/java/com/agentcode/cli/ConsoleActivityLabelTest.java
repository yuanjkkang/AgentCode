package com.agentcode.cli;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConsoleActivityLabelTest {
  @Test
  void activityLabelUsesFixedChineseActions() {
    assertEquals("正在等待模型", ConsoleAgentListener.activityLabel("waiting_model", ""));
    assertEquals("正在执行 grep_files", ConsoleAgentListener.activityLabel("running_tool", "grep_files"));
    assertEquals("正在压缩上下文", ConsoleAgentListener.activityLabel("compacting", "compact"));
  }
}
