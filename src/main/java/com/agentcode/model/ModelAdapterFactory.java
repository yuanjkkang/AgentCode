package com.agentcode.model;

import com.agentcode.config.ModelProtocol;
import com.agentcode.config.RuntimeConfig;
import com.agentcode.tool.ToolRegistry;

/**
 * 按当前配置创建模型适配器。
 *
 * <p>{@code --mock}、协议 Mock、或模型名 mock 任一成立就返回 Mock，不访问外部接口。
 * 循环只依赖 {@link ModelAdapter}，不在这里判断界面种类。
 */
public final class ModelAdapterFactory {
  private ModelAdapterFactory() {
  }

  public static ModelAdapter create(RuntimeConfig config, ToolRegistry tools, boolean mockFlag) {
    RuntimeConfig current = config == null ? RuntimeConfig.DEFAULTS : config;
    if (mockFlag
        || current.protocol() == ModelProtocol.MOCK
        || "mock".equalsIgnoreCase(current.model())) {
      return new MockModelAdapter();
    }
    if (current.protocol() == ModelProtocol.OPENAI) {
      return new OpenAiModelAdapter(current, tools);
    }
    return new AnthropicModelAdapter(current, tools);
  }
}
