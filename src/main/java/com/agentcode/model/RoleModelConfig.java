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
    ModelProtocol protocol,
    boolean useSessionModel
) {
  public static final RoleModelConfig EMPTY = new RoleModelConfig(null, null, null, null);
  /** 显式使用会话模型，合并时压过下层配置。 */
  public static final RoleModelConfig SESSION = new RoleModelConfig(null, null, null, null, true);

  public RoleModelConfig(String model, String baseUrl, String authToken, ModelProtocol protocol) {
    this(model, baseUrl, authToken, protocol, false);
  }

  /** 带独立地址、协议或密钥时，界面不得只改模型名。 */
  public boolean hasOwnEndpoint() {
    return baseUrl != null || authToken != null || protocol != null;
  }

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
