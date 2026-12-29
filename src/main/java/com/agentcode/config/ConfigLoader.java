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

  /** 项目配置是否定义了探索角色。清除该角色时据此决定要不要写入覆盖标记。 */
  public static boolean projectDefinesExploreRole(Path cwd) {
    if (cwd == null) return false;
    Path path = RuntimeConfig.projectDir(cwd).resolve("settings.json");
    if (!Files.exists(path)) return false;
    try {
      return readRoles(MAPPER.readTree(path.toFile())).explore().configured();
    } catch (Exception unreadable) {
      return false;
    }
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
    json.put("protocol", config.protocol().protocolValue());
    json.put("openaiSupportsImages", config.openaiSupportsImages());
    if (config.hasReasoningEffort()) json.put("reasoningEffort", config.reasoningEffort().protocolValue());
    writeRoles(json, config.roles());
    Files.writeString(path, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(json) + "\n");
  }

  public record CliOverrides(String model, int maxTokens, int contextWindow, boolean stripThinking) {
    public static final CliOverrides NONE = new CliOverrides(null, 0, 0, false);
  }

  private static RuntimeConfig fromEnvironment() {
    RuntimeConfig config = RuntimeConfig.DEFAULTS
        .withModel(env("AGENTCODE_MODEL"))
        .withBaseUrl(env("AGENTCODE_BASE_URL"))
        .withAuthToken(env("AGENTCODE_AUTH_TOKEN"))
        .withModelTimeoutSeconds(envInt("AGENTCODE_MODEL_TIMEOUT_SECONDS", 0))
        .withContextWindow(envInt("AGENTCODE_CONTEXT_WINDOW", 0))
        .withStripThinking(envBool("AGENTCODE_STRIP_THINKING"));
    String effort = env("AGENTCODE_REASONING_EFFORT");
    if (effort != null) config = config.withReasoningEffort(ReasoningEffort.fromProtocolValue(effort));
    String protocol = env("AGENTCODE_PROTOCOL");
    if (protocol != null) {
      config = config.withProtocol(ModelProtocol.fromProtocolValue(protocol));
    }
    if (env("AGENTCODE_OPENAI_SUPPORTS_IMAGES") != null) {
      config = config.withOpenaiSupportsImages(envBool("AGENTCODE_OPENAI_SUPPORTS_IMAGES"));
    }
    return config;
  }

  private static String env(String name) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? null : value.trim();
  }

  private static RuntimeConfig fromFile(Path path, JsonNode json) {
    RuntimeConfig overlay = new RuntimeConfig(
        text(json, "model", null),
        text(json, "baseUrl", null),
        text(json, "authToken", null),
        integer(json, "maxOutputTokens", 0),
        integer(json, "maxRetries", -1),
        integer(json, "modelTimeoutSeconds", 0),
        integer(json, "contextWindow", 0),
        json.path("stripThinking").asBoolean(false),
        json.has("protocol") ? ModelProtocol.fromProtocolValue(json.path("protocol").asText()) : null,
        json.path("openaiSupportsImages").asBoolean(false),
        readRoles(json));
    String effort = json.path("reasoningEffort").asText("");
    return effort.isBlank() ? overlay : overlay.withReasoningEffort(ReasoningEffort.fromProtocolValue(effort));
  }

  private static RuntimeConfig mergeFile(RuntimeConfig base, Path path) {
    if (!Files.exists(path)) return base;
    JsonNode json;
    try {
      json = MAPPER.readTree(path.toFile());
    } catch (Exception ignored) {
      return base;
    }
    // 协议无法识别必须失败关闭，不能走读文件失败后的忽略路径。
    if (json.has("protocol") && !json.path("protocol").asText("").isBlank()) {
      ModelProtocol.fromProtocolValue(json.path("protocol").asText());
    }
    try {
      RuntimeConfig overlay = fromFile(path, json);
      if (!json.has("stripThinking")) {
        overlay = overlay.withStripThinking(base.stripThinking());
      }
      if (!json.has("openaiSupportsImages")) {
        overlay = overlay.withOpenaiSupportsImages(base.openaiSupportsImages());
      }
      if (!json.has("protocol") || json.path("protocol").asText("").isBlank()) {
        overlay = overlay.withProtocol(base.protocol());
      }
      return base.merge(overlay);
    } catch (IllegalArgumentException error) {
      throw error;
    } catch (Exception ignored) {
      return base;
    }
  }

  private static void writeRoles(ObjectNode json, com.agentcode.model.RoleModelSettings roles) {
    if (roles == null) return;
    ObjectNode node = json.putObject("roles");
    writeRole(node, "explore", roles.explore());
    writeRole(node, "design", roles.design());
    writeRole(node, "implement", roles.implement());
    writeRole(node, "review", roles.review());
  }

  private static void writeRole(ObjectNode parent, String name, com.agentcode.model.RoleModelConfig role) {
    if (role != null && role.useSessionModel()) {
      parent.putObject(name).put("useSessionModel", true);
      return;
    }
    if (role == null || !role.configured()) return;
    ObjectNode node = parent.putObject(name);
    if (role.model() != null) node.put("model", role.model());
    if (role.baseUrl() != null) node.put("baseUrl", role.baseUrl());
    if (role.authToken() != null) node.put("authToken", role.authToken());
    if (role.protocol() != null) node.put("protocol", role.protocol().protocolValue());
  }

  private static com.agentcode.model.RoleModelSettings readRoles(JsonNode json) {
    JsonNode roles = json.get("roles");
    if (roles == null || !roles.isObject()) return com.agentcode.model.RoleModelSettings.NONE;
    return new com.agentcode.model.RoleModelSettings(
        readRole(roles.get("explore")),
        readRole(roles.get("design")),
        readRole(roles.get("implement")),
        readRole(roles.get("review")));
  }

  private static com.agentcode.model.RoleModelConfig readRole(JsonNode node) {
    if (node == null || !node.isObject()) return com.agentcode.model.RoleModelConfig.EMPTY;
    if (node.path("useSessionModel").asBoolean(false)) return com.agentcode.model.RoleModelConfig.SESSION;
    ModelProtocol protocol = null;
    if (node.has("protocol") && !node.path("protocol").asText("").isBlank()) {
      protocol = ModelProtocol.fromProtocolValue(node.path("protocol").asText());
    }
    return new com.agentcode.model.RoleModelConfig(
        text(node, "model", null),
        text(node, "baseUrl", null),
        text(node, "authToken", null),
        protocol);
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
