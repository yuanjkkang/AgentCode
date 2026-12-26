package com.agentcode.web;

import com.agentcode.tool.FileReviewDecision;
import com.agentcode.tool.FileReviewPrompt;
import com.agentcode.tool.FileReviewRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** 把阻塞式 Diff 审查桥接到 Web UI。取消时完成 future，避免 join 永久阻塞。 */
final class WebFileReviewBroker {
  record PendingReview(String id, String sessionId, FileReviewRequest request, Instant createdAt) {}

  private record Pending(PendingReview review, CompletableFuture<FileReviewDecision> future) {}

  private final Map<String, Pending> pending = new ConcurrentHashMap<>();
  private volatile Consumer<PendingReview> listener = review -> {};

  void onRequest(Consumer<PendingReview> callback) {
    listener = callback == null ? review -> {} : callback;
  }

  FileReviewPrompt promptFor(String sessionId) {
    return request -> {
      String id = UUID.randomUUID().toString();
      PendingReview pendingReview = new PendingReview(id, sessionId, request, Instant.now());
      CompletableFuture<FileReviewDecision> future = new CompletableFuture<>();
      pending.put(id, new Pending(pendingReview, future));
      listener.accept(pendingReview);
      try {
        return future.join();
      } finally {
        pending.remove(id);
      }
    };
  }

  List<PendingReview> pending() {
    return pending.values().stream().map(Pending::review)
        .sorted(java.util.Comparator.comparing(PendingReview::createdAt)).toList();
  }

  PendingReview resolve(String id, boolean accepted, String feedback) {
    Pending item = pending.get(id);
    if (item == null) throw new IllegalArgumentException("审查请求已结束或不存在");
    item.future().complete(accepted ? FileReviewDecision.accept() : FileReviewDecision.reject(feedback));
    return item.review();
  }

  void endTurn(String sessionId) {
    pending.entrySet().removeIf(entry -> {
      if (!entry.getValue().review().sessionId().equals(sessionId)) return false;
      entry.getValue().future().complete(FileReviewDecision.reject("用户停止了本轮"));
      return true;
    });
  }

  void close() {
    for (Pending item : pending.values()) {
      item.future().complete(FileReviewDecision.reject("服务已关闭"));
    }
    pending.clear();
  }
}
