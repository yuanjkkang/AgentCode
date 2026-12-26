package com.agentcode.git;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Git 命令行的统一执行入口。
 *
 * <p>超时后强制结束进程并返回失败结果，不把超时抛给调用方。
 * 默认关闭交互提示，并按字面路径处理 pathspec，避免各服务各自拼环境变量。
 */
public final class GitProcessRunner {
  private GitProcessRunner() {
  }

  public static Result run(Path cwd, Duration timeout, String... command) {
    return run(cwd, timeout, null, command);
  }

  public static Result run(Path cwd, Duration timeout, Path gitIndex, String... command) {
    try {
      ProcessBuilder builder = new ProcessBuilder(command).directory(cwd.toFile());
      builder.redirectErrorStream(false);
      builder.environment().put("GIT_TERMINAL_PROMPT", "0");
      builder.environment().put("GIT_LITERAL_PATHSPECS", "1");
      if (gitIndex != null) {
        builder.environment().put("GIT_INDEX_FILE", gitIndex.toString());
      }
      Process process = builder.start();
      CompletableFuture<String> stdout = read(process.getInputStream());
      CompletableFuture<String> stderr = read(process.getErrorStream());
      if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
        process.destroyForcibly();
        return new Result(-1, "", "Git command timed out");
      }
      return new Result(process.exitValue(), stdout.join(), stderr.join());
    } catch (Exception error) {
      String message = error.getMessage() == null ? error.toString() : error.getMessage();
      return new Result(-1, "", message);
    }
  }

  private static CompletableFuture<String> read(java.io.InputStream stream) {
    return CompletableFuture.supplyAsync(() -> {
      try {
        return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
      } catch (Exception ignored) {
        return "";
      }
    });
  }

  /** 一次 Git 进程的退出码和输出。 */
  public record Result(int exitCode, String stdout, String stderr) {
    public boolean ok() {
      return exitCode == 0;
    }

    public String message() {
      return stderr == null || stderr.isBlank() ? stdout : stderr;
    }
  }
}
