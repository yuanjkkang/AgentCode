package com.agentcode.permissions;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本会话已允许的主机。不写入 {@code permissions.json}，也不在工作区之间共享。
 *
 * <p>进程重启、恢复会话或分叉后清空，需要时重新询问。
 */
public final class SessionNetworkGrants {
  private final Set<String> hosts = ConcurrentHashMap.newKeySet();

  public boolean isAllowed(String host) {
    String normalized = normalize(host);
    return !normalized.isBlank() && hosts.contains(normalized);
  }

  public void allow(String host) {
    String normalized = normalize(host);
    if (!normalized.isBlank()) hosts.add(normalized);
  }

  /** 新会话、恢复或分叉后清空。已允许主机不跨会话继承。 */
  public void clear() {
    hosts.clear();
  }

  private static String normalize(String host) {
    return host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
  }
}
