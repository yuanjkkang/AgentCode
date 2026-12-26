package com.agentcode.permissions;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ConsolePermissionPromptTest {
  @Test
  void headlessEditIsAllowedOnceAndCommandIsDenied() {
    assumeTrue(System.console() == null, "仅在无交互控制台时验证缺省策略");
    ConsolePermissionPrompt prompt = new ConsolePermissionPrompt();

    assertEquals(PermissionDecision.ALLOW_ONCE, prompt.ask(new PermissionRequest(
        PermissionKind.EDIT, "Allow edit", "notes.md", List.of(PermissionDecision.ALLOW_ONCE))));
    assertEquals(PermissionDecision.DENY_ONCE, prompt.ask(new PermissionRequest(
        PermissionKind.COMMAND, "Allow command", "git status", List.of(PermissionDecision.ALLOW_ONCE))));
  }
}
