package com.agentcode.model;

import com.agentcode.config.ModelProtocol;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.tool.ToolRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelAdapterFactoryTest {
  @Test
  void missingProtocolKeepsAnthropicAdapter() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS.withModel("claude-test");

    ModelAdapter adapter = ModelAdapterFactory.create(config, new ToolRegistry(List.of()), false);

    assertInstanceOf(AnthropicModelAdapter.class, adapter);
    assertTrue(adapter.supportsImages());
  }

  @Test
  void openaiProtocolCreatesOpenAiAdapterWithoutImagesByDefault() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS
        .withModel("gpt-test")
        .withProtocol(ModelProtocol.OPENAI);

    ModelAdapter adapter = ModelAdapterFactory.create(config, new ToolRegistry(List.of()), false);

    assertInstanceOf(OpenAiModelAdapter.class, adapter);
    assertFalse(adapter.supportsImages());
  }

  @Test
  void openaiImageSwitchTurnsVisionOn() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS
        .withModel("gpt-test")
        .withProtocol(ModelProtocol.OPENAI)
        .withOpenaiSupportsImages(true);

    ModelAdapter adapter = ModelAdapterFactory.create(config, new ToolRegistry(List.of()), false);

    assertTrue(adapter.supportsImages());
  }

  @Test
  void mockFlagWinsOverOpenaiProtocol() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS
        .withModel("gpt-test")
        .withProtocol(ModelProtocol.OPENAI);

    ModelAdapter adapter = ModelAdapterFactory.create(config, new ToolRegistry(List.of()), true);

    assertInstanceOf(MockModelAdapter.class, adapter);
  }
}
