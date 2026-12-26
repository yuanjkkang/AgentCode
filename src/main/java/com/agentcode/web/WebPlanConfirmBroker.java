package com.agentcode.web;

import com.agentcode.mode.PlanConfirmChoice;
import com.agentcode.mode.PlanConfirmDecision;
import com.agentcode.mode.PlanConfirmPrompt;
import com.agentcode.mode.PlanConfirmRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** 把阻塞式计划确认桥接到 Web UI。取消时完成 future，避免 join 永久阻塞。 */
final class WebPlanConfirmBroker {
  record PendingConfirm(String id, String sessionId, PlanConfirmRequest request, Instant createdAt) {}

  private record Pending(PendingConfirm confirm, CompletableFuture<PlanConfirmDecision> future) {}

  private final Map<String, Pending> pending = new ConcurrentHashMap<>();
  private volatile Consumer<PendingConfirm> listener = confirm -> {};

  void onRequest(Consumer<PendingConfirm> callback) {
    listener = callback == null ? confirm -> {} : callback;
  }

  PlanConfirmPrompt promptFor(String sessionId) {
    return new WebPlanConfirmPrompt(this, sessionId);
  }

  PlanConfirmDecision await(String sessionId, PlanConfirmRequest request) {
    String id = UUID.randomUUID().toString();
    PendingConfirm pendingConfirm = new PendingConfirm(id, sessionId, request, Instant.now());
    CompletableFuture<PlanConfirmDecision> future = new CompletableFuture<>();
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

  PendingConfirm resolve(String id, PlanConfirmChoice choice) {
    Pending item = pending.get(id);
    if (item == null) throw new IllegalArgumentException("计划确认已结束或不存在");
    PlanConfirmChoice resolved = choice == null ? PlanConfirmChoice.STOP : choice;
    item.future().complete(new PlanConfirmDecision(resolved));
    return item.confirm();
  }

  void endTurn(String sessionId) {
    pending.entrySet().removeIf(entry -> {
      if (!entry.getValue().confirm().sessionId().equals(sessionId)) return false;
      entry.getValue().future().complete(new PlanConfirmDecision(PlanConfirmChoice.STOP));
      return true;
    });
  }

  void close() {
    for (Pending item : pending.values()) {
      item.future().complete(new PlanConfirmDecision(PlanConfirmChoice.STOP));
    }
    pending.clear();
  }
}
