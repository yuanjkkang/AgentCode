package com.agentcode.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;

public class ConfigLoader {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /**
   * 按完整优先级链加载配置（从低到高）：
   * 默认值 → 环境变量 → 项目 .agentcode/settings.json → 用户 ~/.agentcode/settings.json
   */
  public RuntimeConfig load() {
    return load(null);
  }

  /** 加载配置；可选 cwd 用于查找项目级配置。 */
  public RuntimeConfig load(Path cwd) {
    RuntimeConfig config = RuntimeConfig.DEFAULTS;
    config = config.merge(fromEnvironment());
    if (cwd != null) {
      config = mergeFile(config, RuntimeConfig.projectDir(cwd).resolve("settings.json"));
    }
    config = mergeFile(config, RuntimeConfig.homeDir().resolve("settings.json"));
    return config;
  }

  /** 把 CLI 覆盖项合并到已加载配置之上。 */
  public static RuntimeConfig applyCliOverrides(RuntimeConfig base, CliOverrides overrides) {
    if (overrides == null) return base;
    RuntimeConfig result = base;
    if (overrides.model() != null && !overrides.model().isBlank()) {
      result = result.withModel(overrides.model());
    }
    if (overrides.maxTokens() > 0) {
      result = result.withMaxOutputTokens(overrides.maxTokens());
    }
    if (overrides.contextWindow() > 0) {
      result = result.withContextWindow(overrides.contextWindow());
    }
    result = result.withStripThinking(overrides.stripThinking());
    return result;
  }

  /** 把用户级设置持久化到 ~/.agentcode/settings.json。 */
  public static void writeUserSettings(RuntimeConfig config) throws Exception {
    Path path = RuntimeConfig.homeDir().resolve("settings.json");
    Files.createDirectories(path.getParent());
    ObjectNode json = MAPPER.createObjectNode();
    json.put("model", config.model());
    json.put("baseUrl", config.baseUrl());
    json.put("authToken", config.authToken());
    json.put("maxOutputTokens", config.maxOutputTokens());
    json.put("maxRetries", config.maxRetries());
    json.put("modelTimeoutSeconds", config.modelTimeoutSeconds());
    json.put("contextWindow", config.contextWindow());
    json.put("stripThinking", config.stripThinking());
    Files.writeString(path, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(json) + "\n");
  }

  public record CliOverrides(String model, int maxTokens, int contextWindow, boolean stripThinking) {
    public static final CliOverrides NONE = new CliOverrides(null, 0, 0, false);
  }

  private static RuntimeConfig fromEnvironment() {
    return RuntimeConfig.DEFAULTS
        .withModel(env("AGENTCODE_MODEL"))
        .withBaseUrl(env("AGENTCODE_BASE_URL"))
        .withAuthToken(env("AGENTCODE_AUTH_TOKEN"))
        .withModelTimeoutSeconds(envInt("AGENTCODE_MODEL_TIMEOUT_SECONDS", 0))
        .withContextWindow(envInt("AGENTCODE_CONTEXT_WINDOW", 0))
        .withStripThinking(envBool("AGENTCODE_STRIP_THINKING"));
  }

  private static String env(String name) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? null : value.trim();
  }

  private static RuntimeConfig fromFile(Path path) {
    if (!Files.exists(path)) {
      return RuntimeConfig.DEFAULTS;
    }
    try {
      JsonNode json = MAPPER.readTree(path.toFile());
      return new RuntimeConfig(
          text(json, "model", null),
          text(json, "baseUrl", null),
          text(json, "authToken", null),
          integer(json, "maxOutputTokens", 0),
          integer(json, "maxRetries", -1),
          integer(json, "modelTimeoutSeconds", 0),
          integer(json, "contextWindow", 0),
          json.path("stripThinking").asBoolean(false));
    } catch (Exception error) {
      return RuntimeConfig.DEFAULTS;
    }
  }

  private static RuntimeConfig mergeFile(RuntimeConfig base, Path path) {
    if (!Files.exists(path)) return base;
    try {
      JsonNode json = MAPPER.readTree(path.toFile());
      RuntimeConfig overlay = fromFile(path);
      if (!json.has("stripThinking")) {
        overlay = overlay.withStripThinking(base.stripThinking());
      }
      return base.merge(overlay);
    } catch (Exception ignored) {
      return base;
    }
  }

  private static String text(JsonNode json, String field, String fallback) {
    JsonNode value = json.get(field);
    return value == null || value.isNull() ? fallback : value.asText();
  }

  private static int integer(JsonNode json, String field, int fallback) {
    JsonNode value = json.get(field);
    return value == null || !value.canConvertToInt() ? fallback : value.asInt();
  }

  private static boolean envBool(String name) {
    String value = System.getenv(name);
    return "true".equalsIgnoreCase(value) || "1".equals(value);
  }

  private static int envInt(String name, int fallback) {
    String value = env(name);
    if (value == null) return fallback;
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException ignored) {
      return fallback;
    }
  }
}
