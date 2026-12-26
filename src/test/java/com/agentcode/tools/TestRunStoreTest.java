package com.agentcode.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestRunStoreTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void failedTestWritesAtMostFortySummaryLinesAndDoesNotThrow() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-test-run-fail");
    Path mvn = cwd.resolve("mvn");
    StringBuilder script = new StringBuilder("#!/bin/sh\n");
    script.append("echo 'Tests run: 3, Failures: 3'\n");
    for (int i = 1; i <= 50; i++) {
      script.append("echo 'FAILURE line ").append(i).append("'\n");
    }
    script.append("exit 1\n");
    Files.writeString(mvn, script.toString());
    Files.setPosixFilePermissions(mvn, EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE));

    TestRunStore store = new TestRunStore();
    store.beginTurn();
    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "./mvn test"),
        context(cwd).withTestRunStore(store));

    assertFalse(result.ok(), result.output());
    assertEquals(1, store.thisTurn().size());
    TestRunResult recorded = store.thisTurn().getFirst();
    assertFalse(recorded.passed());
    assertEquals(1, recorded.exitCode());
    assertTrue(recorded.summary().lines().count() <= 40, recorded.summary());
    assertTrue(recorded.summary().contains("FAILURE") || recorded.summary().contains("Failures"),
        recorded.summary());
    assertEquals(recorded, store.latest());
  }

  @Test
  void echoMvnTestIsNotRecordedAsATest() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-test-run-echo");
    TestRunStore store = new TestRunStore();
    store.beginTurn();
    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "echo mvn test"),
        context(cwd).withTestRunStore(store));

    assertTrue(result.ok(), result.output());
    assertTrue(store.thisTurn().isEmpty());
  }

  private static ToolContext context(Path cwd) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-test-run", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    return new ToolContext(cwd, permissions);
  }
}
