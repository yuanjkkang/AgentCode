package com.agentcode.delivery;

import com.agentcode.session.SessionStore;
import java.nio.file.Path;

/** 把交付控制器接到会话存储。恢复失败时按日常路径继续，不阻断会话。 */
public final class DeliverySessionBinding {
  private DeliverySessionBinding() {
  }

  public static DeliveryController attach(Path cwd, SessionStore sessions, String sessionId) {
    DeliveryController controller = new DeliveryController(cwd);
    restore(controller, sessions, sessionId);
    persist(controller, sessions, sessionId);
    return controller;
  }

  public static void restore(DeliveryController controller, SessionStore sessions, String sessionId) {
    if (controller == null) return;
    if (sessions == null || sessionId == null || sessionId.isBlank()) {
      controller.restore(DeliverySessionState.idle());
      return;
    }
    try {
      DeliverySessionState restored = DeliveryStateCodec.fromJson(sessions.loadDeliveryState(sessionId));
      controller.restore(restored);
    } catch (Exception ignored) {
      controller.restore(DeliverySessionState.idle());
    }
  }

  public static void persist(DeliveryController controller, SessionStore sessions, String sessionId) {
    if (controller == null) return;
    controller.setPersistHook(() -> {
      if (sessions == null || sessionId == null || sessionId.isBlank()) return;
      try {
        String json = DeliveryStateCodec.toJson(controller.snapshot());
        if (!json.isBlank()) sessions.appendDeliveryState(sessionId, json);
      } catch (Exception ignored) {
        // 交付状态保存失败不能打断当前交互。
      }
    });
  }
}
