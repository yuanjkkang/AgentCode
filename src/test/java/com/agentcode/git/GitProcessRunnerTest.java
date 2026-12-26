package com.agentcode.git;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitProcessRunnerTest {
  @Test
  void runsGitVersionSuccessfully() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-git-runner");

    GitProcessRunner.Result result = GitProcessRunner.run(cwd, Duration.ofSeconds(10), "git", "--version");

    assertEquals(0, result.exitCode());
    assertTrue(result.stdout().toLowerCase().contains("git version"));
  }

  @Test
  void returnsFailureWhenCommandTimesOut() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-git-timeout");

    GitProcessRunner.Result result = GitProcessRunner.run(cwd, Duration.ofMillis(50), "sleep", "2");

    assertEquals(-1, result.exitCode());
    assertTrue(result.stderr().contains("timed out"));
  }
}
