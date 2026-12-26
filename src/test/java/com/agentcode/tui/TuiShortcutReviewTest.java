package com.agentcode.tui;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionResponse;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TuiShortcutReviewTest {
  @Test
  void writeShortcutReturnsWhileReviewIsPending() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-tui-shortcut-review");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    TuiApp app = new TuiApp(DefaultTools.create(), new MockModelAdapter(), cwd, 4, RuntimeConfig.DEFAULTS);
    app.prepareHeadless();

    ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      Future<Boolean> submitted = worker.submit(() -> TuiCommands.execute("/write hello.txt::after", app));
      waitUntilPending(app);
      assertTrue(submitted.get(1, TimeUnit.SECONDS), "快捷命令应在审查等待期间把控制权交回事件循环");
      assertNotNull(app.pendingApproval() != null ? app.pendingApproval() : app.pendingReview());

      if (app.pendingApproval() != null) {
        app.pendingApproval().future().complete(new PermissionResponse(PermissionDecision.ALLOW_ONCE));
        waitUntilReview(app);
      }
      app.pendingReview().future().complete(com.agentcode.tool.FileReviewDecision.accept());
      waitUntilFile(cwd.resolve("hello.txt"), "after");
      assertEquals("after", Files.readString(cwd.resolve("hello.txt")));
    } finally {
      worker.shutdownNow();
    }
  }

  private static void waitUntilPending(TuiApp app) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (System.nanoTime() < deadline) {
      if (app.pendingApproval() != null || app.pendingReview() != null) return;
      Thread.sleep(20);
    }
    throw new AssertionError("快捷命令没有进入权限或 Diff 审查");
  }

  private static void waitUntilReview(TuiApp app) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (System.nanoTime() < deadline) {
      if (app.pendingReview() != null) return;
      Thread.sleep(20);
    }
    throw new AssertionError("权限通过后没有进入 Diff 审查");
  }

  private static void waitUntilFile(Path file, String expected) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (System.nanoTime() < deadline) {
      if (Files.exists(file) && expected.equals(Files.readString(file))) return;
      Thread.sleep(20);
    }
    throw new AssertionError("接受审查后文件没有更新");
  }
}
