package com.agentcode.model;

import com.agentcode.config.EffortFallbackState;
import com.agentcode.config.ReasoningEffort;

/** 单次模型请求的附加选项。{@code effort} 是实际档位，{@code configured} 是用户配置的档位。 */
public record ModelCallOptions(ReasoningEffort effort, ReasoningEffort configured, EffortFallbackState fallback) {
  public static final ModelCallOptions NONE = new ModelCallOptions(ReasoningEffort.DEFAULT, ReasoningEffort.DEFAULT, null);

  public ModelCallOptions {
    if (effort == null) effort = ReasoningEffort.DEFAULT;
    if (configured == null) configured = effort;
    if (fallback == null && effort.isSent()) fallback = new EffortFallbackState();
  }
}
