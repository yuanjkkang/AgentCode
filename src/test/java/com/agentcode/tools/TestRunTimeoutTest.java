package com.agentcode.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestRunTimeoutTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void timedOutTestCommandIsNotRecordedAsFailure() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-test-timeout");
    Path mvn = cwd.resolve("mvn");
    Files.writeString(mvn, """
        #!/bin/sh
        sleep 5
        echo 'Tests run: 1, Failures: 0'
        """);
    Files.setPosixFilePermissions(mvn, EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE));
    TestRunStore store = new TestRunStore();
    store.beginTurn();
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-test-timeout", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);

    var result = DefaultTools.create().execute("run_command",
        MAPPER.createObjectNode().put("command", "./mvn test").put("timeout", 1),
        new ToolContext(cwd, permissions).withTestRunStore(store));

    assertFalse(result.ok(), result.output());
    assertTrue(result.output().toLowerCase().contains("timed out"), result.output());
    assertTrue(store.thisTurn().isEmpty(), store.thisTurn().toString());
  }
}
