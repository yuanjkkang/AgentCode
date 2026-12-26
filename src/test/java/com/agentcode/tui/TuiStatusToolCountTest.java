package com.agentcode.tui;

import com.agentcode.config.RuntimeConfig;
import com.agentcode.manage.ManagementStore;
import com.agentcode.mcp.FakeMcpServer;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.model.MockModelAdapter;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.WorkspaceServices;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TuiStatusToolCountTest {
  @Test
  void statusToolCountIncludesSessionMcpTools() throws Exception {
    Path home = Files.createTempDirectory("agentcode-tui-status-home");
    Path cwd = Files.createTempDirectory("agentcode-tui-status-project");
    System.setProperty("agentcode.home", home.toString());
    Path script = FakeMcpServer.write(cwd);
    Files.writeString(cwd.resolve(".mcp.json"), """
        { "mcpServers": { "demo": { "command": "node", "args": ["%s"], "protocol": "content-length" } } }
        """.formatted(script.toAbsolutePath()));
    SessionMcpCatalog catalog = new SessionMcpCatalog(new ManagementStore());
    var tools = DefaultTools.create(WorkspaceServices.createDefault(cwd), catalog);
    TuiApp app = new TuiApp(tools, new MockModelAdapter(), cwd, 4, RuntimeConfig.DEFAULTS,
        null, null, null, catalog);
    app.prepareHeadless();

    TuiCommands.execute("/status", app);

    String status = app.transcriptSnapshot().stream()
        .filter(entry -> entry instanceof TranscriptEntry.Assistant)
        .map(entry -> ((TranscriptEntry.Assistant) entry).body())
        .reduce((first, second) -> second)
        .orElse("");
    int expected = tools.list().size() + catalog.toolsFor(cwd).size();
    assertTrue(status.contains("tools=" + expected), status);
  }
}
