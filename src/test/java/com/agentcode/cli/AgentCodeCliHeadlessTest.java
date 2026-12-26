package com.agentcode.cli;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCodeCliHeadlessTest {
  @Test
  void printTaskExitsZeroAndWritesFinalText() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-headless-qa");
    Captured captured = execute("-p", "某个公开类在哪个包", "--mock", "--cwd", cwd.toString());

    assertEquals(0, captured.exitCode(), captured.stderr());
    assertTrue(captured.stdout().contains("Mock response"), captured.stdout());
  }

  @Test
  void printWithWebExitsUsage() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-headless-web");
    Captured captured = execute("-p", "任务", "--web", "--mock", "--cwd", cwd.toString());

    assertEquals(2, captured.exitCode());
    assertTrue(captured.stderr().contains("-p"), captured.stderr());
  }

  @Test
  void printWithWebWithoutTaskDoesNotWaitForStdin() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-headless-web-empty");
    Captured captured = execute("-p", "--web", "--mock", "--cwd", cwd.toString());

    assertEquals(2, captured.exitCode());
    assertTrue(captured.stderr().contains("-p"), captured.stderr());
  }

  @Test
  void outputFormatWithoutPrintExitsUsage() {
    Captured captured = execute("--output-format", "json");

    assertEquals(2, captured.exitCode());
    assertTrue(captured.stderr().contains("--output-format"), captured.stderr());
  }

  @Test
  void positionalWithoutPrintExitsUsage() {
    Captured captured = execute("任务");

    assertEquals(2, captured.exitCode());
    assertTrue(captured.stderr().contains("位置参数"), captured.stderr());
  }

  @Test
  void printKeepsFollowingModeOption() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-headless-mode");
    Files.writeString(cwd.resolve("hello.txt"), "before");
    Captured captured = execute("-p", "--mode", "edit", "某个公开类在哪个包",
        "--mock", "--cwd", cwd.toString());

    assertEquals(0, captured.exitCode(), captured.stderr());
    assertTrue(captured.stdout().contains("Mock response"), captured.stdout());
  }

  @Test
  void jsonPrintWritesParseableObject() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-headless-json");
    Captured captured = execute("-p", "问答", "--output-format", "json",
        "--mock", "--cwd", cwd.toString());
    var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(captured.stdout());

    assertEquals(0, captured.exitCode(), captured.stderr());
    assertTrue(json.has("result"));
    assertTrue(json.has("sessionId"));
    assertTrue(json.has("deniedActions"));
    assertTrue(json.has("tests"));
    assertTrue(json.has("skippedDiffReview"));
  }

  @Test
  void jsonUsageErrorStillWritesJsonObject() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-headless-json-usage");
    Captured captured = execute("-p", "--web", "--output-format", "json",
        "--mock", "--cwd", cwd.toString());
    var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(captured.stdout());

    assertEquals(2, captured.exitCode());
    assertTrue(json.path("isError").asBoolean());
    assertTrue(json.has("result"));
    assertTrue(json.has("deniedActions"));
    assertTrue(json.has("tests"));
    assertTrue(json.has("skippedDiffReview"));
  }

  @Test
  void jsonUnavailableWorktreeStillWritesJsonObject() throws Exception {
    Path cwd = com.agentcode.fs.CanonicalPath.resolve(
        Files.createTempDirectory("agentcode-cli-headless-worktree"));
    var store = new com.agentcode.session.SessionStore(cwd);
    var messages = java.util.List.<com.agentcode.core.ChatMessage>of(
        new com.agentcode.core.ChatMessage.SystemMessage("sys"),
        new com.agentcode.core.ChatMessage.UserMessage("old"));
    store.save("parent01", messages, 0);
    store.createFork("child01", "parent01", 2, "fork", messages, 1,
        cwd.resolve("missing-worktree").toString(), "branch", "HEAD");
    Captured captured = execute("-p", "问答", "--resume", "child01",
        "--output-format", "json", "--mock", "--cwd", cwd.toString());
    var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(captured.stdout());

    assertEquals(1, captured.exitCode(), captured.stdout() + captured.stderr());
    assertTrue(json.path("isError").asBoolean());
  }

  @Test
  void jsonRuntimeFailureStillWritesJsonObject() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-cli-headless-json-runtime");
    Captured captured = execute("-p", "问答", "--resume", "missing-session",
        "--output-format", "json", "--mock", "--cwd", cwd.toString());
    var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(captured.stdout());

    assertEquals(1, captured.exitCode(), captured.stdout() + captured.stderr());
    assertTrue(json.path("isError").asBoolean());
  }

  @Test
  void jsonMissingCwdKeepsStdoutParseable() throws Exception {
    Path missing = Files.createTempDirectory("agentcode-cli-missing-cwd").resolve("no-such-dir");
    Captured captured = execute("-p", "问答", "--output-format", "json",
        "--mock", "--cwd", missing.toString());
    var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(captured.stdout());

    assertEquals(2, captured.exitCode(), captured.stdout() + captured.stderr());
    assertTrue(json.path("isError").asBoolean());
    assertTrue(captured.stderr().contains("--cwd"), captured.stderr());
  }

  private static Captured execute(String... args) {
    PrintStream originalOut = System.out;
    PrintStream originalErr = System.err;
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    try {
      System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
      System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
      int exit = new CommandLine(new AgentCodeCli()).execute(args);
      return new Captured(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    } finally {
      System.setOut(originalOut);
      System.setErr(originalErr);
    }
  }

  private record Captured(int exitCode, String stdout, String stderr) {
  }
}
