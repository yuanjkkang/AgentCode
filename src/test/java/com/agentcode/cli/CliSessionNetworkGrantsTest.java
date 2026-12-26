package com.agentcode.cli;

import com.agentcode.core.AgentLoop;
import com.agentcode.core.ChatMessage;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliSessionNetworkGrantsTest {
  @Test
  void newResumeAndForkDoNotKeepPreviousHostGrants() throws Exception {
    Path cwd = com.agentcode.fs.CanonicalPath.resolve(
        Files.createTempDirectory("agentcode-cli-network-grants"));
    PermissionManager permissions = new PermissionManager(cwd);
    var tools = DefaultTools.create();
    var session = new CliSession(cwd, permissions,
        new AgentLoop(new MockModelAdapter(), tools, new ToolContext(cwd, permissions), 4));
    session.messages.add(new ChatMessage.UserMessage("记住这次会话"));
    session.save();
    String originalId = session.sessionId;
    session.permissions.networkGrants().allow("example.com");
    assertTrue(session.permissions.networkGrants().isAllowed("example.com"));

    CliCommands.execute("/new", session, tools, new MockModelAdapter(),
        com.agentcode.config.RuntimeConfig.DEFAULTS, cwd);
    assertFalse(session.permissions.networkGrants().isAllowed("example.com"));

    session.permissions.networkGrants().allow("example.com");
    CliCommands.execute("/resume " + originalId, session, tools, new MockModelAdapter(),
        com.agentcode.config.RuntimeConfig.DEFAULTS, cwd);
    assertFalse(session.permissions.networkGrants().isAllowed("example.com"));

    session.permissions.networkGrants().allow("example.org");
    CliCommands.execute("/fork", session, tools, new MockModelAdapter(),
        com.agentcode.config.RuntimeConfig.DEFAULTS, cwd);
    assertFalse(session.permissions.networkGrants().isAllowed("example.org"));
  }
}
