package com.agentcode.web;

import com.agentcode.delivery.DeliveryConfirmChoice;
import com.agentcode.delivery.DeliveryConfirmDecision;
import com.agentcode.delivery.DeliveryConfirmPrompt;
import com.agentcode.delivery.DeliveryConfirmRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** 把阻塞式交付确认桥接到 Web UI。取消时完成 future，避免 join 永久阻塞。 */
final class WebDeliveryConfirmBroker {
  record PendingConfirm(String id, String sessionId, DeliveryConfirmRequest request, Instant createdAt) {}

  private record Pending(PendingConfirm confirm, CompletableFuture<DeliveryConfirmDecision> future) {}

  private final Map<String, Pending> pending = new ConcurrentHashMap<>();
  private volatile Consumer<PendingConfirm> listener = confirm -> {};

  void onRequest(Consumer<PendingConfirm> callback) {
    listener = callback == null ? confirm -> {} : callback;
  }

  DeliveryConfirmPrompt promptFor(String sessionId) {
    return new WebDeliveryConfirmPrompt(this, sessionId);
  }

  DeliveryConfirmDecision await(String sessionId, DeliveryConfirmRequest request) {
    String id = UUID.randomUUID().toString();
    PendingConfirm pendingConfirm = new PendingConfirm(id, sessionId, request, Instant.now());
    CompletableFuture<DeliveryConfirmDecision> future = new CompletableFuture<>();
    pending.put(id, new Pending(pendingConfirm, future));
    listener.accept(pendingConfirm);
    try {
      return future.join();
    } finally {
      pending.remove(id);
    }
  }

  List<PendingConfirm> pending() {
    return pending.values().stream().map(Pending::confirm)
        .sorted(java.util.Comparator.comparing(PendingConfirm::createdAt)).toList();
  }

  PendingConfirm resolve(String id, DeliveryConfirmChoice choice) {
    Pending item = pending.get(id);
    if (item == null) throw new IllegalArgumentException("交付确认已结束或不存在");
    DeliveryConfirmChoice resolved = choice == null ? DeliveryConfirmChoice.STOP : choice;
    item.future().complete(new DeliveryConfirmDecision(resolved));
    return item.confirm();
  }

  void endTurn(String sessionId) {
    pending.entrySet().removeIf(entry -> {
      if (!entry.getValue().confirm().sessionId().equals(sessionId)) return false;
      entry.getValue().future().complete(new DeliveryConfirmDecision(DeliveryConfirmChoice.STOP));
      return true;
    });
  }

  void close() {
    for (Pending item : pending.values()) {
      item.future().complete(new DeliveryConfirmDecision(DeliveryConfirmChoice.STOP));
    }
    pending.clear();
  }
}
