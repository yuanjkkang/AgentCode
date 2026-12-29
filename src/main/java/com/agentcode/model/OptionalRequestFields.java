package com.agentcode.model;

import com.agentcode.core.AgentLoopListener;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Locale;

/** 两种协议共用的可选请求字段处理：服务明确拒绝时去掉该字段再发。 */
final class OptionalRequestFields {
  static final String EFFORT_UNSUPPORTED = "当前模型不支持推理强度设置，已改用模型默认";

  private OptionalRequestFields() {
  }

  static boolean shouldSendEffort(Object adapter, ModelCallOptions options) {
    return options != null && options.effort().isSent()
        && !options.fallback().isRejected(adapter, options.configured());
  }

  static boolean rejects(int status, String errorBody, String... markers) {
    if ((status != 400 && status != 422) || errorBody == null) return false;
    String lower = errorBody.toLowerCase(Locale.ROOT);
    for (String marker : markers) {
      if (lower.contains(marker)) return true;
    }
    return false;
  }

  static boolean dropRejectedEffort(Object adapter, ObjectNode body, String field, ModelCallOptions options,
      int status, String errorBody, AgentLoopListener listener) {
    if (!body.has(field) || !rejects(status, errorBody, "reasoning", "effort", "output_config")) return false;
    body.remove(field);
    if (options.fallback().markRejected(adapter, options.configured())) listener.onModelNotice(EFFORT_UNSUPPORTED);
    return true;
  }
}
