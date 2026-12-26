package com.agentcode.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ModelDisplayTest {
  @Test
  void mockFlagShowsMockInsteadOfConfiguredModel() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS.withModel("deepseek-flash");

    assertEquals("mock", ModelDisplay.modelName(config, true));
  }

  @Test
  void configuredModelNameIsShownWhenNotMock() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS.withModel("deepseek-flash");

    assertEquals("deepseek-flash", ModelDisplay.modelName(config, false));
  }
}
