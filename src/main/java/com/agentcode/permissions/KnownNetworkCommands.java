package com.agentcode.permissions;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 事先能判断要访问网络的命令，以及能从参数里解析出的主机。 */
final class KnownNetworkCommands {
  private KnownNetworkCommands() {
  }

  static boolean needsNetwork(String command, List<String> args) {
    String canonical = canonical(command);
    List<String> safeArgs = args == null ? List.of() : args;
    if (List.of("curl", "wget").contains(canonical)) return true;
    if ("npm".equals(canonical) && hasAny(safeArgs, "install", "i", "ci", "update")) return true;
    if (List.of("pip", "pip3").contains(canonical) && hasAny(safeArgs, "install")) return true;
    if ("git".equals(canonical) && hasAny(safeArgs, "fetch", "pull")) return true;
    return false;
  }

  static List<String> hosts(String command, List<String> args) {
    Set<String> hosts = new LinkedHashSet<>();
    List<String> tokens = new ArrayList<>();
    if (command != null) tokens.add(command);
    if (args != null) tokens.addAll(args);
    for (String token : tokens) {
      String host = hostOf(token);
      if (host != null) hosts.add(host);
    }
    return List.copyOf(hosts);
  }

  private static boolean hasAny(List<String> args, String... names) {
    for (String arg : args) {
      String value = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
      for (String name : names) {
        if (name.equals(value)) return true;
      }
    }
    return false;
  }

  private static String hostOf(String token) {
    if (token == null || token.isBlank()) return null;
    String value = token.trim();
    if (!value.contains("://")) return null;
    try {
      URI uri = URI.create(value);
      String host = uri.getHost();
      return host == null || host.isBlank() ? null : host.toLowerCase(Locale.ROOT);
    } catch (IllegalArgumentException ignored) {
      return null;
    }
  }

  private static String canonical(String command) {
    String normalized = command == null ? "" : command.trim().replace('\\', '/');
    int slash = normalized.lastIndexOf('/');
    String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
    String lower = base.toLowerCase(Locale.ROOT);
    for (String suffix : List.of(".exe", ".cmd", ".bat", ".com", ".ps1")) {
      if (lower.endsWith(suffix) && lower.length() > suffix.length()) {
        return lower.substring(0, lower.length() - suffix.length());
      }
    }
    return lower;
  }
}
