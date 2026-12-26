package com.agentcode.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import com.agentcode.manage.ManagementStore;
import com.agentcode.tool.ToolDefinition;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class McpService {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final ManagementStore store;
  private final Path cwd;

  public McpService() {
    this(new ManagementStore(), Path.of("").toAbsolutePath().normalize());
  }

  public McpService(ManagementStore store) {
    this(store, Path.of("").toAbsolutePath().normalize());
  }

  public McpService(ManagementStore store, Path cwd) {
    this.store = store;
    this.cwd = cwd.toAbsolutePath().normalize();
  }

  public List<McpServerConfig> configuredServers() {
    return merge().servers();
  }

  /** 按用户、工作区 .mcp.json、.agentcode/mcp.json 合并。后者覆盖前者。 */
  public McpMergeResult merge() {
    Path root = CanonicalPath.resolve(cwd);
    PathRuleService rules = PathRuleService.defaultFor(root);
    rules.reload(root);
    Map<String, McpServerConfig> servers = new LinkedHashMap<>();
    Map<String, String> sources = new LinkedHashMap<>();
    List<String> errors = new ArrayList<>();
    Map<String, String> tokens = readTokens();
    try {
      collectServers(store.readMcp(), servers, sources, "user", true, tokens, root);
    } catch (Exception error) {
      errors.add("无法解析用户 mcp.json：" + message(error));
    }
    if (rules.snapshot().valid()) {
      readProjectFile(root.resolve(".mcp.json"), ".mcp.json", servers, sources, "project-mcp", tokens, errors, root);
      readProjectFile(root.resolve(".agentcode").resolve("mcp.json"), ".agentcode/mcp.json", servers, sources,
          "project-agentcode", tokens, errors, root);
    }
    List<McpServerStatus> statuses = new ArrayList<>();
    for (McpServerConfig server : servers.values()) {
      statuses.add(new McpServerStatus(server.name(), sources.getOrDefault(server.name(), "user"), true, ""));
    }
    return new McpMergeResult(new ArrayList<>(servers.values()), statuses, errors);
  }

  /** 合并配置后探测每个服务器是否能列出工具。文件级错误仍保留。 */
  public McpMergeResult status() {
    McpMergeResult merged = merge();
    Map<String, String> sources = new LinkedHashMap<>();
    for (McpServerStatus status : merged.statuses()) sources.put(status.name(), status.source());
    List<McpServerStatus> statuses = new ArrayList<>();
    for (McpServerConfig server : merged.servers()) {
      statuses.add(probe(server, sources.getOrDefault(server.name(), "user")));
    }
    return new McpMergeResult(merged.servers(), statuses, merged.errors());
  }

  public List<McpToolSummary> listTools() {
    List<McpToolSummary> tools = new ArrayList<>();
    for (McpServerConfig server : configuredServers()) {
      try {
        tools.addAll(runOnServer(server, new McpClientOperation<List<McpToolSummary>>() {
          @Override public List<McpToolSummary> runStdio(McpClient client) throws Exception { return client.listTools(); }
          @Override public List<McpToolSummary> runHttp(McpHttpClient client) throws Exception { return client.listTools(); }
        }));
      } catch (Exception error) {
        tools.add(new McpToolSummary(server.name(), "(error)", error.getMessage()));
      }
    }
    return tools;
  }

  public List<ToolDefinition> createBackedTools() {
    List<ToolDefinition> definitions = new ArrayList<>();
    for (McpServerConfig server : configuredServers()) {
      try {
        for (McpToolSummary tool : runOnServer(server, new McpClientOperation<List<McpToolSummary>>() {
          @Override public List<McpToolSummary> runStdio(McpClient client) throws Exception { return client.listTools(); }
          @Override public List<McpToolSummary> runHttp(McpHttpClient client) throws Exception { return client.listTools(); }
        })) {
          definitions.add(new McpBackedTool(server, tool));
        }
      } catch (Exception ignored) {
        // 某个服务器失败不能阻断本地工具。
      }
    }
    return definitions;
  }

  private static void readProjectFile(
      Path file,
      String label,
      Map<String, McpServerConfig> servers,
      Map<String, String> sources,
      String source,
      Map<String, String> tokens,
      List<String> errors,
      Path workingDirectory) {
    if (!Files.isRegularFile(file)) return;
    try {
      collectServers(MAPPER.readTree(file.toFile()), servers, sources, source, true, tokens, workingDirectory);
    } catch (Exception error) {
      errors.add("无法解析 " + label + "：" + message(error));
    }
  }

  private static McpServerStatus probe(McpServerConfig server, String source) {
    try {
      runOnServer(server, new McpClientOperation<List<McpToolSummary>>() {
        @Override public List<McpToolSummary> runStdio(McpClient client) throws Exception { return client.listTools(); }
        @Override public List<McpToolSummary> runHttp(McpHttpClient client) throws Exception { return client.listTools(); }
      });
      return new McpServerStatus(server.name(), source, true, "");
    } catch (Exception error) {
      return new McpServerStatus(server.name(), source, false, message(error));
    }
  }

  private static String message(Exception error) {
    return error.getMessage() == null ? error.toString() : error.getMessage();
  }

  /** 把调用分发给对应客户端（HTTP 用 McpHttpClient，stdio 用 McpClient）。 */
  public static <T> T runOnServer(McpServerConfig server, McpClientOperation<T> operation) throws Exception {
    if (server.isHttp()) {
      try (McpHttpClient client = new McpHttpClient(server)) {
        return operation.runHttp(client);
      }
    }
    return withProtocolFallback(server, operation);
  }

  private Map<String, String> readTokens() {
    Map<String, String> tokens = new LinkedHashMap<>();
    try {
      JsonNode raw = store.readMcpTokens();
      for (Iterator<String> it = raw.fieldNames(); it.hasNext();) {
        String name = it.next();
        String token = raw.path(name).asText("").trim();
        if (!token.isBlank()) tokens.put(name, token);
      }
    } catch (Exception ignored) {
      // Token 文件是可选的。
    }
    return tokens;
  }

  private static void collectServers(
      JsonNode config,
      Map<String, McpServerConfig> servers,
      Map<String, String> sources,
      String source,
      boolean overwrite,
      Map<String, String> tokens,
      Path workingDirectory
  ) {
    JsonNode root = config.path("mcpServers").isObject() ? config.path("mcpServers") : config;
    for (Iterator<String> it = root.fieldNames(); it.hasNext();) {
      String name = it.next();
      JsonNode entry = root.get(name);
      if (!overwrite && servers.containsKey(name)) continue;
      sources.put(name, source);

      // HTTP MCP 服务器（有 url 字段而不是 command）
      String url = text(entry, "url", "");
      if (!url.isBlank()) {
        Map<String, String> env = parseEnv(entry.path("env"), tokens.get(name));
        mergeHeaders(entry.path("headers"), env);
        servers.put(name, new McpServerConfig(name, "", List.of(), "auto", env, url)
            .withWorkingDirectory(workingDirectory));
        continue;
      }

      // Stdio MCP 服务器
      String command = entry.path("command").asText("");
      if (command.isBlank()) continue;
      List<String> args = new ArrayList<>();
      for (JsonNode arg : entry.path("args")) args.add(arg.asText());
      String protocol = normalizeProtocol(entry.path("protocol").asText("auto"));
      servers.put(name, new McpServerConfig(name, command, args, protocol, parseEnv(entry.path("env"), tokens.get(name)))
          .withWorkingDirectory(workingDirectory));
    }
  }

  /** 把 MCP 头合并进环境变量表，供 McpHttpClient 作为 HTTP 头发送。 */
  static void mergeHeaders(JsonNode headers, Map<String, String> env) {
    if (headers == null || !headers.isObject()) return;
    for (Iterator<String> it = headers.fieldNames(); it.hasNext();) {
      String key = it.next();
      String value = headers.path(key).asText("");
      if (!key.isBlank() && !value.isBlank()) {
        // 用前缀区分普通环境变量；McpHttpClient 会去掉该前缀。
        env.putIfAbsent("MCP_HEADER_" + key, value);
      }
    }
  }

  private static Map<String, String> parseEnv(JsonNode env, String token) {
    Map<String, String> values = new LinkedHashMap<>();
    if (env.isObject()) {
      for (Iterator<String> it = env.fieldNames(); it.hasNext();) {
        String key = it.next();
        values.put(key, interpolateEnv(env.path(key).asText("")));
      }
    }
    if (token != null && !token.isBlank()) {
      values.putIfAbsent("MCP_BEARER_TOKEN", token);
      values.putIfAbsent("MCP_AUTH_TOKEN", token);
    }
    return values;
  }

  private static String interpolateEnv(String value) {
    if (!value.startsWith("$") || value.length() <= 1) return value;
    String name = value.substring(1);
    return System.getenv().getOrDefault(name, value);
  }

  private static String normalizeProtocol(String protocol) {
    return switch (protocol) {
      case "auto" -> "auto";
      case "newline-json" -> "newline-json";
      case "content-length" -> "content-length";
      case "stdio", "" -> "auto";
      default -> "auto";
    };
  }

  public static List<String> protocolCandidates(String protocol) {
    return switch (normalizeProtocol(protocol)) {
      case "newline-json" -> List.of("newline-json");
      case "content-length" -> List.of("content-length");
      default -> List.of("content-length", "newline-json");
    };
  }

  public static <T> T withProtocolFallback(McpServerConfig server, McpClientOperation<T> operation) throws Exception {
    Exception lastError = null;
    for (String protocol : protocolCandidates(server.protocol())) {
      McpServerConfig attempt = server.withProtocol(protocol);
      try (McpClient client = new McpClient(attempt)) {
        return operation.runStdio(client);
      } catch (Exception error) {
        lastError = error;
      }
    }
    throw lastError == null ? new IllegalStateException("No MCP protocol candidates for " + server.name()) : lastError;
  }

  private static String text(JsonNode json, String field, String fallback) {
    JsonNode value = json.get(field);
    return value == null || value.isNull() ? fallback : value.asText();
  }

  /** 同时支持 HTTP 和 stdio 传输的 MCP 客户端接口。 */
  @FunctionalInterface
  public interface McpClientOperation<T> {
    T runStdio(McpClient client) throws Exception;

    /** 默认实现：HTTP 传输调用同名方法。需要时可覆盖。 */
    default T runHttp(McpHttpClient client) throws Exception {
      throw new UnsupportedOperationException("HTTP transport not supported for this operation");
    }
  }
}
