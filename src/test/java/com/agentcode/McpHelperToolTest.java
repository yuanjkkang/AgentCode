package com.agentcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.manage.ManagementStore;
import com.agentcode.mcp.FakeMcpServer;
import com.agentcode.mcp.SessionMcpCatalog;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import com.agentcode.tools.WorkspaceServices;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpHelperToolTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void defaultToolsIncludeMcpResourceAndPromptHelpers() {
    Set<String> names = DefaultTools.create().list().stream()
        .map(tool -> tool.name())
        .collect(Collectors.toSet());

    assertTrue(names.contains("list_mcp_resources"));
    assertTrue(names.contains("read_mcp_resource"));
    assertTrue(names.contains("list_mcp_prompts"));
    assertTrue(names.contains("get_mcp_prompt"));
  }

  @Test
  void readResourceReportsUnknownServer() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mcp-helper-test");
    Path home = Files.createTempDirectory("agentcode-mcp-helper-home");
    System.setProperty("agentcode.home", home.toString());

    var result = DefaultTools.create().execute("read_mcp_resource",
        MAPPER.createObjectNode().put("server", "missing").put("uri", "file://example"),
        new ToolContext(cwd, new PermissionManager(cwd, new PermissionStore(Files.createTempFile("permissions-mcp-helper", ".json")),
            request -> PermissionDecision.ALLOW_ONCE)));

    assertFalse(result.ok());
    assertTrue(result.output().contains("Unknown MCP server: missing"));
  }

  @Test
  void helperUsesCatalogServersForExecutionWorkspace() throws Exception {
    Path home = Files.createTempDirectory("agentcode-mcp-helper-catalog-home");
    Path boot = Files.createTempDirectory("agentcode-mcp-helper-boot");
    Path work = Files.createTempDirectory("agentcode-mcp-helper-work");
    System.setProperty("agentcode.home", home.toString());
    Path bootScript = FakeMcpServer.write(boot);
    Path workScript = FakeMcpServer.write(work);
    Files.writeString(boot.resolve(".mcp.json"), """
        { "mcpServers": { "boot": { "command": "node", "args": ["%s"], "protocol": "content-length" } } }
        """.formatted(bootScript.toAbsolutePath()));
    Files.writeString(work.resolve(".mcp.json"), """
        { "mcpServers": { "work": { "command": "node", "args": ["%s"], "protocol": "content-length" } } }
        """.formatted(workScript.toAbsolutePath()));
    SessionMcpCatalog catalog = new SessionMcpCatalog(new ManagementStore());
    var tools = DefaultTools.create(WorkspaceServices.createDefault(work), catalog);

    var result = tools.execute("list_mcp_resources", MAPPER.createObjectNode(),
        new ToolContext(work, new PermissionManager(work, new PermissionStore(
            Files.createTempFile("permissions-mcp-helper-catalog", ".json")),
            request -> PermissionDecision.ALLOW_ONCE)));

    assertTrue(result.ok(), result.output());
    assertTrue(result.output().contains("work: file://demo"), result.output());
    assertFalse(result.output().contains("boot:"), result.output());
  }
}
