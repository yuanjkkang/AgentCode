package com.agentcode.sandbox;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class UnisolatedCommandSandboxTest {
  @Test
  void unisolatedSandboxReportsUnisolatedLabel() {
    CommandSandbox sandbox = new UnisolatedCommandSandbox();

    assertFalse(sandbox.status().isolated());
    assertEquals("未隔离", sandbox.status().label());
  }
}
