package com.agentcode.web;

import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalPrompt;
import com.agentcode.permissions.CommandApprovalRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** 把阻塞式命令合并确认桥接到 Web UI。取消时完成 future，避免 join 永久阻塞。 */
final class WebCommandApprovalBroker {
  record PendingApproval(String id, String sessionId, CommandApprovalRequest request, Instant createdAt) {}

  private record Pending(PendingApproval approval, CompletableFuture<CommandApprovalDecision> future) {}

  private final Map<String, Pending> pending = new ConcurrentHashMap<>();
  private volatile Consumer<PendingApproval> listener = approval -> {};

  void onRequest(Consumer<PendingApproval> callback) {
    listener = callback == null ? approval -> {} : callback;
  }

  CommandApprovalPrompt promptFor(String sessionId) {
    return new WebCommandApprovalPrompt(this, sessionId);
  }

  CommandApprovalDecision await(String sessionId, CommandApprovalRequest request) {
    String id = UUID.randomUUID().toString();
    PendingApproval pendingApproval = new PendingApproval(id, sessionId, request, Instant.now());
    CompletableFuture<CommandApprovalDecision> future = new CompletableFuture<>();
    pending.put(id, new Pending(pendingApproval, future));
    listener.accept(pendingApproval);
    try {
      return future.join();
    } finally {
      pending.remove(id);
    }
  }

  List<PendingApproval> pending() {
    return pending.values().stream().map(Pending::approval)
        .sorted(java.util.Comparator.comparing(PendingApproval::createdAt)).toList();
  }

  PendingApproval resolve(String id, CommandApprovalDecision decision) {
    Pending item = pending.get(id);
    if (item == null) throw new IllegalArgumentException("命令确认已结束或不存在");
    item.future().complete(sanitize(item.approval().request(), decision));
    return item.approval();
  }

  /** 只接受本次请求里出现过的主机和外部路径。 */
  static CommandApprovalDecision sanitize(CommandApprovalRequest request, CommandApprovalDecision decision) {
    if (decision == null || !decision.commandAllowed() || request == null) {
      return CommandApprovalDecision.deny();
    }
    java.util.ArrayList<String> hosts = new java.util.ArrayList<>();
    for (String host : decision.allowedNetworkHosts()) {
      if (host == null || host.isBlank()) continue;
      boolean requested = request.networkHosts().stream().anyMatch(item -> item.equalsIgnoreCase(host));
      if (requested && hosts.stream().noneMatch(item -> item.equalsIgnoreCase(host))) hosts.add(host);
    }
    java.util.ArrayList<java.nio.file.Path> paths = new java.util.ArrayList<>();
    for (java.nio.file.Path path : decision.allowedOutsidePaths()) {
      if (path == null) continue;
      java.nio.file.Path normalized = com.agentcode.fs.CanonicalPath.resolve(path);
      boolean requested = request.outsidePaths().stream()
          .anyMatch(item -> com.agentcode.fs.CanonicalPath.resolve(item).equals(normalized));
      if (requested) paths.add(normalized);
    }
    boolean unparsed = request.needsNetwork() && request.networkHosts().isEmpty() && decision.allowUnparsedNetwork();
    return new CommandApprovalDecision(true, hosts, unparsed, paths, decision.remember());
  }

  void endTurn(String sessionId) {
    pending.entrySet().removeIf(entry -> {
      if (!entry.getValue().approval().sessionId().equals(sessionId)) return false;
      entry.getValue().future().complete(CommandApprovalDecision.deny());
      return true;
    });
  }

  void close() {
    for (Pending item : pending.values()) {
      item.future().complete(CommandApprovalDecision.deny());
    }
    pending.clear();
  }
}
