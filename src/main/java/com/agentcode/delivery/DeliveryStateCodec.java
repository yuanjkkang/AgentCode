package com.agentcode.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 交付快照和会话事件之间的 JSON 编解码。损坏时返回空，由恢复方按日常路径处理。 */
public final class DeliveryStateCodec {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private DeliveryStateCodec() {
  }

  public static String toJson(DeliverySessionState state) {
    if (state == null) return "";
    try {
      return MAPPER.writeValueAsString(state);
    } catch (Exception error) {
      return "";
    }
  }

  public static DeliverySessionState fromJson(String json) {
    if (json == null || json.isBlank()) return null;
    try {
      return MAPPER.readValue(json, DeliverySessionState.class);
    } catch (Exception error) {
      return null;
    }
  }
}
