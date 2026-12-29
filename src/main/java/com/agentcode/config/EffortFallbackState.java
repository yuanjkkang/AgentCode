package com.agentcode.config;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * 一个会话内已被服务拒绝的推理强度。由会话对象持有，多个会话共用适配器时互不影响。
 * 按适配器实例和配置档位区分，更换模型或档位后会重新尝试。
 */
public final class EffortFallbackState {
  private final Map<Object, ReasoningEffort> rejected = new IdentityHashMap<>();

  public synchronized boolean isRejected(Object adapter, ReasoningEffort configured) {
    return rejected.get(adapter) == configured;
  }

  /** 返回 true 表示首次记录，调用方据此只提示一次。 */
  public synchronized boolean markRejected(Object adapter, ReasoningEffort configured) {
    return rejected.put(adapter, configured) != configured;
  }
}
