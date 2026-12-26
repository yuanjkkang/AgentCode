package com.agentcode.cli;

import com.agentcode.mode.AgentMode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeadlessLaunchTest {
  @Test
  void printFlagWithTaskEntersHeadless() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(true, "找出 Greeter", null, false, false, false,
        null, null, true, ""));

    assertTrue(parsed.headless());
    assertEquals("找出 Greeter", parsed.task());
    assertEquals(0, parsed.usageExitCode());
  }

  @Test
  void missingTaskOnTerminalExitsUsage() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(true, "", null, false, false, false,
        null, null, true, ""));

    assertEquals(2, parsed.usageExitCode());
    assertTrue(parsed.errorMessage().contains("任务"));
  }

  @Test
  void printWithWebIsUsageError() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(true, "任务", null, false, true, false,
        null, null, true, ""));

    assertEquals(2, parsed.usageExitCode());
  }

  @Test
  void outputFormatWithoutPrintIsUsageError() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(false, null, null, false, false, false,
        null, "json", true, ""));

    assertEquals(2, parsed.usageExitCode());
  }

  @Test
  void positionalTaskWithoutPrintIsUsageError() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(false, null, "任务", false, false, false,
        null, null, true, ""));

    assertEquals(2, parsed.usageExitCode());
  }

  @Test
  void printReadsStdinWhenNotTerminal() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(true, "", null, false, false, false,
        null, null, false, "从管道来的任务"));

    assertTrue(parsed.headless());
    assertEquals("从管道来的任务", parsed.task());
    assertEquals(0, parsed.usageExitCode());
  }

  @Test
  void printDoesNotTreatFollowingOptionAsTask() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(true, "", "改文件", false, false, false,
        "edit", null, true, ""));

    assertEquals("改文件", parsed.task());
    assertEquals(AgentMode.EDIT_TURN, parsed.mode());
  }

  @Test
  void unknownModeIsUsageError() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(true, "任务", null, false, false, false,
        "nope", null, true, ""));

    assertEquals(2, parsed.usageExitCode());
  }

  @Test
  void interactiveLaunchWithoutPrintStaysInteractive() {
    HeadlessLaunch.Parsed parsed = HeadlessLaunch.parse(request(false, null, null, false, false, false,
        null, null, true, ""));

    assertFalse(parsed.headless());
    assertEquals(0, parsed.usageExitCode());
  }

  private static HeadlessLaunch.Request request(
      boolean printRequested,
      String printTask,
      String positionalTask,
      boolean tui,
      boolean web,
      boolean chooseFolder,
      String modeOverride,
      String outputFormat,
      boolean stdinIsTerminal,
      String stdinText
  ) {
    return new HeadlessLaunch.Request(printRequested, printTask, positionalTask, tui, web, chooseFolder,
        modeOverride, outputFormat, stdinIsTerminal, stdinText);
  }
}
