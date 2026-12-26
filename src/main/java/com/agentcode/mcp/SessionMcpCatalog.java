package com.agentcode.mcp;

import com.agentcode.fs.CanonicalPath;
import com.agentcode.fs.PathRuleService;
import com.agentcode.manage.ManagementStore;
import com.agentcode.tool.ToolDefinition;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按执行工作区缓存 MCP 合并结果，向本轮提供动态工具。
 *
 * <p>不把动态工具写入进程级共享注册表。
 */
public final class SessionMcpCatalog {
  private final ManagementStore store;
  private final Map<Path, CachedCatalog> cache = new ConcurrentHashMap<>();

  public SessionMcpCatalog() {
    this(new ManagementStore());
  }

  public SessionMcpCatalog(ManagementStore store) {
    this.store = store == null ? new ManagementStore() : store;
  }

  public List<ToolDefinition> toolsFor(Path executionCwd) {
    CachedCatalog cached = cached(executionCwd);
    if (cached.tools() != null) return cached.tools();
    List<ToolDefinition> tools = new McpService(store, cached.root()).createBackedTools();
    CachedCatalog updated = cached.withTools(tools);
    cache.put(cached.root(), updated);
    return tools;
  }

  public ToolDefinition find(Path executionCwd, String toolName) {
    if (toolName == null) return null;
    for (ToolDefinition tool : toolsFor(executionCwd)) {
      if (toolName.equals(tool.name())) return tool;
    }
    return null;
  }

  public List<McpServerConfig> serversFor(Path executionCwd) {
    return cached(executionCwd).merge().servers();
  }

  public McpMergeResult statusFor(Path executionCwd) {
    CachedCatalog cached = cached(executionCwd);
    if (cached.status() != null) return cached.status();
    McpMergeResult status = new McpService(store, cached.root()).status();
    cache.put(cached.root(), cached.withStatus(status));
    return status;
  }

  private CachedCatalog cached(Path executionCwd) {
    Path root = CanonicalPath.resolve(executionCwd);
    String key = cacheKey(root);
    CachedCatalog cached = cache.get(root);
    if (cached != null && key.equals(cached.key())) return cached;
    McpMergeResult merge = new McpService(store, root).merge();
    CachedCatalog created = new CachedCatalog(root, key, merge, null, null);
    cache.put(root, created);
    return created;
  }

  private String cacheKey(Path root) {
    PathRuleService rules = PathRuleService.defaultFor(root);
    rules.reload(root);
    return root + "|" + digest(root.resolve(".mcp.json")) + "|"
        + digest(root.resolve(".agentcode").resolve("mcp.json")) + "|"
        + digest(storeHomeMcp()) + "|" + rules.snapshot().valid();
  }

  private Path storeHomeMcp() {
    return com.agentcode.config.RuntimeConfig.homeDir().resolve("mcp.json");
  }

  private static String digest(Path file) {
    try {
      if (!Files.isRegularFile(file)) return "missing";
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(Files.readAllBytes(file));
      return HexFormat.of().formatHex(digest.digest());
    } catch (Exception error) {
      return "unreadable";
    }
  }

  private record CachedCatalog(
      Path root, String key, McpMergeResult merge, List<ToolDefinition> tools, McpMergeResult status) {
    CachedCatalog withTools(List<ToolDefinition> nextTools) {
      return new CachedCatalog(root, key, merge, nextTools, status);
    }

    CachedCatalog withStatus(McpMergeResult nextStatus) {
      return new CachedCatalog(root, key, merge, tools, nextStatus);
    }
  }
}
