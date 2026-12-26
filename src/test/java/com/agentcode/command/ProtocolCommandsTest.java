package com.agentcode.command;

import com.agentcode.config.ModelProtocol;
import com.agentcode.config.RuntimeConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolCommandsTest {
  @Test
  void viewPrintsCurrentProtocol() {
    var result = ProtocolCommands.handle("/protocol", RuntimeConfig.DEFAULTS);

    assertEquals("anthropic", result.message());
    assertNull(result.updatedConfig());
  }

  @Test
  void switchReturnsUpdatedConfig() {
    var result = ProtocolCommands.handle("/protocol openai", RuntimeConfig.DEFAULTS);

    assertEquals(ModelProtocol.OPENAI, result.updatedConfig().protocol());
  }

  @Test
  void unknownProtocolIsRejected() {
    var result = ProtocolCommands.handle("/protocol gemini", RuntimeConfig.DEFAULTS);

    assertNull(result.updatedConfig());
    assertTrue(result.message().contains("anthropic"));
    assertTrue(result.message().contains("openai"));
    assertTrue(result.message().contains("mock"));
  }
}
