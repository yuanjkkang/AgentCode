package com.agentcode.cli;

import com.agentcode.permissions.CommandApprovalRequest;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleCommandApprovalPromptTest {
  @Test
  void numberedHostSelectionDoesNotGrantOutsidePaths() {
    var request = new CommandApprovalRequest(
        "curl https://a.example https://b.example",
        true,
        "curl can transfer data to/from network",
        true,
        List.of("a.example", "b.example"),
        List.of(Path.of("/tmp/outside.txt")));

    var decision = ConsoleCommandApprovalPrompt.decisionFromAnswer(request, "1");

    assertTrue(decision.commandAllowed());
    assertEquals(List.of("a.example"), decision.allowedNetworkHosts());
    assertTrue(decision.allowedOutsidePaths().isEmpty());
  }
}
