package com.agentcode.sandbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.CommandApprovalDecision;
import com.agentcode.permissions.CommandApprovalRequest;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.permissions.SessionNetworkGrants;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class OutsidePathRetryTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void deniedOutsideWriteAsksOnceAndRetriesOnce() throws Exception {
    assumeTrue(System.getProperty("os.name", "").toLowerCase().contains("mac"));
    Path cwd = Files.createTempDirectory("agentcode-outside-retry");
    Path outsideDir = Path.of(System.getProperty("user.home"),
        "agentcode-outside-retry-" + cwd.getFileName());
    Files.createDirectories(outsideDir);
    Path outsideFile = outsideDir.resolve("allowed.txt");
    Path siblingFile = outsideDir.resolve("sibling.txt");
    Files.writeString(cwd.resolve("write_outside.py"),
        "from pathlib import Path\n"
            + "Path(r'" + outsideFile + "').write_text('ok')\n"
            + "try:\n"
            + "    Path(r'" + siblingFile + "').write_text('sibling')\n"
            + "except Exception:\n"
            + "    pass\n");
    List<CommandApprovalRequest> approvals = new ArrayList<>();
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-outside-retry", ".json")),
        request -> com.agentcode.permissions.PermissionDecision.ALLOW_ONCE,
        null,
        request -> {
          approvals.add(request);
          if (!request.outsidePaths().isEmpty()) {
            return new CommandApprovalDecision(true, List.of(), false, request.outsidePaths());
          }
          return CommandApprovalDecision.allowCommand();
        },
        new SessionNetworkGrants());

    try {
      var result = DefaultTools.create().execute("run_command",
          MAPPER.createObjectNode().put("command", "python3 write_outside.py"),
          new ToolContext(cwd, permissions));

      assertTrue(result.ok(), result.output());
      assertTrue(Files.exists(outsideFile), result.output());
      assertFalse(Files.exists(siblingFile), "retry opened the parent directory");
      assertEquals(2, approvals.size());
      assertTrue(approvals.get(0).needsCommandApproval());
      assertTrue(approvals.get(0).outsidePaths().isEmpty());
      assertFalse(approvals.get(1).needsCommandApproval());
      assertEquals(1, approvals.get(1).outsidePaths().size());
    } finally {
      Files.deleteIfExists(outsideFile);
      Files.deleteIfExists(siblingFile);
      Files.deleteIfExists(outsideDir);
    }
  }
}
