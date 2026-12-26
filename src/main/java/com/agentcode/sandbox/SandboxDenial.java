package com.agentcode.sandbox;

import com.agentcode.fs.CanonicalPath;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从命令输出里识别网络或工作区外路径拒绝。普通非零退出不算。 */
public final class SandboxDenial {
  private static final Pattern QUOTED_PATH = Pattern.compile(
      "(?:Operation not permitted|Permission denied|EPERM|EACCES)[:\\s]+['\"]?(/[^'\"\\n]+)");
  private static final Pattern BARE_PATH = Pattern.compile(
      "(/[^\\s'\"]+)(?::\\s*)?(?:Operation not permitted|Permission denied)");

  private SandboxDenial() {
  }

  public static boolean looksLikeOutsideDenial(String output) {
    if (output == null || output.isBlank()) return false;
    String text = output.toLowerCase(Locale.ROOT);
    return text.contains("operation not permitted")
        || text.contains("permission denied")
        || text.contains("eperm")
        || text.contains("eacces")
        || text.contains("sandbox-exec");
  }

  public static boolean looksLikeNetworkDenial(String output) {
    if (output == null || output.isBlank()) return false;
    String text = output.toLowerCase(Locale.ROOT);
    return text.contains("network is unreachable")
        || text.contains("connection refused")
        || text.contains("nodename nor servname")
        || text.contains("could not resolve host")
        || text.contains("failed to connect")
        || text.contains("network access denied")
        || (text.contains("sandbox") && text.contains("network"));
  }

  /** 从命令、脚本和失败输出里找出这次网络拒绝涉及的主机。找不到时返回空列表。 */
  public static java.util.List<String> networkHosts(String output, java.util.List<String> parts, Path workspaceRoot) {
    java.util.LinkedHashSet<String> hosts = new java.util.LinkedHashSet<>();
    collectHosts(output, hosts);
    if (parts != null) {
      for (String part : parts) {
        collectHosts(part, hosts);
        collectHostsFromWorkspaceFile(part, workspaceRoot, hosts);
      }
    }
    return java.util.List.copyOf(hosts);
  }

  private static final Pattern HOST_IN_URL = Pattern.compile("(?i)https?://([^/\\s:'\"]+)");
  private static final Pattern HOST_AFTER_ERROR = Pattern.compile(
      "(?i)(?:could not resolve host|failed to connect to|nodename nor servname provided,? or not known)[:\\s]+([^\\s:'\"]+)");

  private static void collectHosts(String text, java.util.Set<String> hosts) {
    if (text == null || text.isBlank()) return;
    Matcher urls = HOST_IN_URL.matcher(text);
    while (urls.find()) addHost(hosts, urls.group(1));
    Matcher errors = HOST_AFTER_ERROR.matcher(text);
    while (errors.find()) addHost(hosts, errors.group(1));
  }

  private static void collectHostsFromWorkspaceFile(String part, Path workspaceRoot, java.util.Set<String> hosts) {
    if (part == null || part.isBlank() || workspaceRoot == null) return;
    try {
      Path file = workspaceRoot.resolve(part);
      if (!java.nio.file.Files.isRegularFile(file) || java.nio.file.Files.size(file) > 64_000) return;
      collectHosts(java.nio.file.Files.readString(file), hosts);
    } catch (Exception ignored) {
      // 读不到脚本时只根据命令和输出判断主机。
    }
  }

  private static void addHost(java.util.Set<String> hosts, String raw) {
    if (raw == null || raw.isBlank()) return;
    String host = raw.trim().toLowerCase(java.util.Locale.ROOT);
    int colon = host.indexOf(':');
    if (colon > 0) host = host.substring(0, colon);
    if (!host.isBlank()) hosts.add(host);
  }

  public static Path outsidePath(String output, Path workspaceRoot) {
    if (output == null) return null;
    Matcher quoted = QUOTED_PATH.matcher(output);
    if (quoted.find()) return existingOutside(quoted.group(1), workspaceRoot);
    Matcher bare = BARE_PATH.matcher(output);
    if (bare.find()) return existingOutside(bare.group(1), workspaceRoot);
    return null;
  }

  private static Path existingOutside(String raw, Path workspaceRoot) {
    if (raw == null || raw.isBlank()) return null;
    Path path = CanonicalPath.resolve(Path.of(raw.trim()));
    if (workspaceRoot != null) {
      Path workspace = CanonicalPath.resolve(workspaceRoot);
      if (path.equals(workspace) || path.startsWith(workspace)) return null;
    }
    return path;
  }
}
