package com.agentcode.tui;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.core.ChatMessage;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.session.SessionStore;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TuiSessionNetworkGrantsTest {
  @Test
  void resumeByIdDoesNotKeepPreviousHostGrants() throws Exception {
    Path cwd = com.agentcode.fs.CanonicalPath.resolve(
        Files.createTempDirectory("agentcode-tui-network-grants"));
    String originalId = "sessresume";
    new SessionStore(cwd).save(originalId, List.of(
        new ChatMessage.SystemMessage("system"),
        new ChatMessage.UserMessage("记住这次会话")), 0);

    TuiApp app = new TuiApp(DefaultTools.create(), new MockModelAdapter(), cwd, 4, RuntimeConfig.DEFAULTS);
    app.prepareHeadless();
    app.permissions().networkGrants().allow("example.com");
    assertTrue(app.permissions().networkGrants().isAllowed("example.com"));

    app.resumeSessionById(originalId);

    assertFalse(app.permissions().networkGrants().isAllowed("example.com"));
  }
}
