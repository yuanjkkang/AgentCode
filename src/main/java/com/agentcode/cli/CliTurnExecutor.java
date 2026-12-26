package com.agentcode.cli;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.ChatMessage;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 在工作线程执行一轮 CLI 任务，并提供协作式取消。
 *
 * <p>取消只调用 {@link AgentLoop#cancel()}，不打断工作线程，
 * 这样当前模型请求或工具可以跑完，再由循环写入 {@code (Interrupted)}。
 */
final class CliTurnExecutor {
  private final AgentLoop loop;
  private volatile boolean running;

  CliTurnExecutor(AgentLoop loop) {
    this.loop = loop;
  }

  boolean isRunning() {
    return running;
  }

  /** 新一轮开始前清除上一轮取消标记，并允许随后的取消请求生效。 */
  void prepare() {
    loop.resetCancellation();
    running = true;
  }

  /** 若当前没有正在执行的一轮，取消请求会被忽略。 */
  void cancel() {
    if (running) loop.cancel();
  }

  List<ChatMessage> runTurn(List<ChatMessage> messages) throws Exception {
    if (!running) prepare();
    ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
      Thread thread = new Thread(runnable, "agentcode-cli-turn");
      thread.setDaemon(true);
      return thread;
    });
    try {
      Future<List<ChatMessage>> future = worker.submit(() -> loop.runTurn(messages));
      return future.get();
    } catch (ExecutionException error) {
      Throwable cause = error.getCause() == null ? error : error.getCause();
      if (cause instanceof Exception exception) throw exception;
      throw error;
    } finally {
      running = false;
      worker.shutdown();
    }
  }
}
