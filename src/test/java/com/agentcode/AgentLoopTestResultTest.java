package com.agentcode;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.AgentLoopListener;
import com.agentcode.core.ChatMessage;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.TestRunResult;
import com.agentcode.tool.TestRunStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopTestResultTest {
  @Test
  void failedTestNotifiesListenerAndTurnContinues() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-test-result");
    Path mvn = cwd.resolve("mvn");
    Files.writeString(mvn, """
        #!/bin/sh
        echo 'Tests run: 3, Failures: 3'
        echo 'FAILURE boom'
        exit 1
        """);
    Files.setPosixFilePermissions(mvn, EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE));

    TestRunStore store = new TestRunStore();
    List<TestRunResult> seen = new ArrayList<>();
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-loop-test", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    AgentLoop loop = new AgentLoop(
        new MockModelAdapter(),
        DefaultTools.create(),
        new ToolContext(cwd, permissions).withTestRunStore(store),
        8,
        new AgentLoopListener() {
          @Override
          public void onTestResult(TestRunResult result) {
            seen.add(result);
          }
        },
        200_000);
    loop.setTestRunStore(store);

    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("run ./mvn test")));

    assertEquals(1, seen.size());
    assertFalse(seen.getFirst().passed());
    assertTrue(messages.stream().anyMatch(ChatMessage.AssistantMessage.class::isInstance));
    assertFalse(messages.stream()
        .filter(ChatMessage.AssistantMessage.class::isInstance)
        .map(ChatMessage.AssistantMessage.class::cast)
        .anyMatch(message -> message.content() != null && message.content().contains("Reached maximum")));
  }
}
