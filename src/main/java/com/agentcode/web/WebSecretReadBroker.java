package com.agentcode.web;

import com.agentcode.fs.SecretReadDecision;
import com.agentcode.fs.SecretReadPrompt;
import com.agentcode.fs.SecretReadRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** 把阻塞式敏感读取确认桥接到 Web UI。取消时完成 future，避免 join 永久阻塞。 */
final class WebSecretReadBroker {
  record PendingRead(String id, String sessionId, SecretReadRequest request, Instant createdAt) {}

  private record Pending(PendingRead read, CompletableFuture<SecretReadDecision> future) {}

  private final Map<String, Pending> pending = new ConcurrentHashMap<>();
  private volatile Consumer<PendingRead> listener = read -> {};

  void onRequest(Consumer<PendingRead> callback) {
    listener = callback == null ? read -> {} : callback;
  }

  SecretReadPrompt promptFor(String sessionId) {
    return new WebSecretReadPrompt(this, sessionId);
  }

  SecretReadDecision await(String sessionId, SecretReadRequest request) {
    String id = UUID.randomUUID().toString();
    PendingRead pendingRead = new PendingRead(id, sessionId, request, Instant.now());
    CompletableFuture<SecretReadDecision> future = new CompletableFuture<>();
    pending.put(id, new Pending(pendingRead, future));
    listener.accept(pendingRead);
    try {
      return future.join();
    } finally {
      pending.remove(id);
    }
  }

  List<PendingRead> pending() {
    return pending.values().stream().map(Pending::read)
        .sorted(java.util.Comparator.comparing(PendingRead::createdAt)).toList();
  }

  PendingRead resolve(String id, boolean allowed) {
    Pending item = pending.get(id);
    if (item == null) throw new IllegalArgumentException("敏感读取确认已结束或不存在");
    item.future().complete(allowed ? SecretReadDecision.allow() : SecretReadDecision.deny());
    return item.read();
  }

  void endTurn(String sessionId) {
    pending.entrySet().removeIf(entry -> {
      if (!entry.getValue().read().sessionId().equals(sessionId)) return false;
      entry.getValue().future().complete(SecretReadDecision.deny());
      return true;
    });
  }

  void close() {
    for (Pending item : pending.values()) {
      item.future().complete(SecretReadDecision.deny());
    }
    pending.clear();
  }
}
