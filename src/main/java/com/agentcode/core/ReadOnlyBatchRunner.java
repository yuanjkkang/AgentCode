package com.agentcode.core;

import com.agentcode.tool.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;

/**
 * 切分并执行同一批里的只读调用。工作线程只跑工具本身，结果按提交顺序交回。
 * 取消时不打断已开始的任务。
 */
final class ReadOnlyBatchRunner {
  static final int MAX_PARALLEL = 4;
  static final int MAX_EXPLORE = 3;

  /** {@code task} 为空表示不预先执行。 */
  record Job(Callable<ToolResult> task, boolean explore) {
  }

  private ReadOnlyBatchRunner() {
  }

  /** 返回从 {@code start} 开始的连续可并行调用的结束下标。 */
  static int segmentEnd(int start, int size, IntPredicate parallel) {
    int end = start;
    while (end < size && parallel.test(end)) end++;
    return end;
  }

  @SuppressWarnings("unchecked")
  static List<ToolResult> run(List<Job> jobs, BooleanSupplier cancelled, Runnable onIdle) {
    ExecutorService pool = Executors.newFixedThreadPool(Math.min(MAX_PARALLEL, jobs.size()), runnable -> {
      Thread thread = new Thread(runnable, "agentcode-readonly-tool");
      thread.setDaemon(true);
      return thread;
    });
    Semaphore explorePermits = new Semaphore(MAX_EXPLORE);
    try {
      Future<ToolResult>[] futures = new Future[jobs.size()];
      // 先提交普通调用，避免等待探索许可的任务占满线程。
      for (boolean explorePhase : new boolean[] {false, true}) {
        for (int i = 0; i < jobs.size(); i++) {
          Job job = jobs.get(i);
          if (job.explore() != explorePhase) continue;
          if (job.task() == null) {
            futures[i] = CompletableFuture.completedFuture(null);
            continue;
          }
          futures[i] = pool.submit(() -> {
            if (job.explore()) explorePermits.acquireUninterruptibly();
            try {
              return cancelled.getAsBoolean() ? null : job.task().call();
            } finally {
              if (job.explore()) explorePermits.release();
            }
          });
        }
      }
      List<ToolResult> results = new ArrayList<>();
      for (Future<ToolResult> future : futures) {
        try {
          results.add(await(future, onIdle));
        } catch (ExecutionException error) {
          Throwable cause = error.getCause() == null ? error : error.getCause();
          results.add(ToolResult.error(cause.getMessage() == null ? cause.toString() : cause.getMessage()));
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          results.add(ToolResult.error("工具执行被中断"));
        }
      }
      return results;
    } finally {
      pool.shutdown();
    }
  }

  /** 等待期间定期让循环线程处理子任务提示。 */
  static <T> T await(Future<T> future, Runnable onIdle) throws ExecutionException, InterruptedException {
    while (true) {
      try {
        T value = future.get(200, TimeUnit.MILLISECONDS);
        onIdle.run();
        return value;
      } catch (TimeoutException waiting) {
        onIdle.run();
      }
    }
  }
}
