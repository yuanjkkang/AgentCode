package com.agentcode.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelProtocolTest {
  @Test
  void blankProtocolDefaultsToAnthropic() {
    assertEquals(ModelProtocol.ANTHROPIC, ModelProtocol.fromProtocolValue(null));
    assertEquals(ModelProtocol.ANTHROPIC, ModelProtocol.fromProtocolValue(""));
    assertEquals(ModelProtocol.ANTHROPIC, ModelProtocol.fromProtocolValue("  "));
  }

  @Test
  void knownValuesParseCaseInsensitively() {
    assertEquals(ModelProtocol.OPENAI, ModelProtocol.fromProtocolValue("openai"));
    assertEquals(ModelProtocol.MOCK, ModelProtocol.fromProtocolValue("MOCK"));
    assertEquals("anthropic", ModelProtocol.ANTHROPIC.protocolValue());
  }

  @Test
  void unknownProtocolFailsClosed() {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> ModelProtocol.fromProtocolValue("gemini"));
    assertTrue(error.getMessage().contains("anthropic"));
    assertTrue(error.getMessage().contains("openai"));
    assertTrue(error.getMessage().contains("mock"));
  }
}
