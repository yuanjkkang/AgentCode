package com.agentcode.model;

import com.agentcode.config.ModelProtocol;

/**
 * 某一角色的可选覆盖。空字段表示沿用当前会话配置。
 *
 * <p>密钥只存在内存和本地配置里，展示时不得写出。
 */
public record RoleModelConfig(
    String model,
    String baseUrl,
    String authToken,
    ModelProtocol protocol
) {
  public static final RoleModelConfig EMPTY = new RoleModelConfig(null, null, null, null);

  public RoleModelConfig {
    model = blankToNull(model);
    baseUrl = blankToNull(baseUrl);
    authToken = blankToNull(authToken);
  }

  public boolean configured() {
    return model != null || baseUrl != null || authToken != null || protocol != null;
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
