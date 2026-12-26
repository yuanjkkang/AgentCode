package com.agentcode.mcp;

import com.agentcode.manage.ManagementStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionMcpCatalogTest {
  @Test
  void toolsAndServersFollowEachExecutionWorkspace() throws Exception {
    Path home = Files.createTempDirectory("agentcode-catalog-home");
    Path first = Files.createTempDirectory("agentcode-catalog-a");
    Path second = Files.createTempDirectory("agentcode-catalog-b");
    System.setProperty("agentcode.home", home.toString());
    Files.writeString(first.resolve(".mcp.json"), """
        { "mcpServers": { "alpha": { "command": "node", "args": ["a.js"] } } }
        """);
    Files.writeString(second.resolve(".mcp.json"), """
        { "mcpServers": { "beta": { "command": "node", "args": ["b.js"] } } }
        """);

    SessionMcpCatalog catalog = new SessionMcpCatalog(new ManagementStore());
    assertEquals("alpha", catalog.serversFor(first).getFirst().name());
    assertEquals("beta", catalog.serversFor(second).getFirst().name());
    assertTrue(catalog.serversFor(first).stream().noneMatch(server -> "beta".equals(server.name())));
  }

  @Test
  void toolsForFollowsEachExecutionWorkspace() throws Exception {
    Path home = Files.createTempDirectory("agentcode-catalog-tools-home");
    Path first = Files.createTempDirectory("agentcode-catalog-tools-a");
    Path second = Files.createTempDirectory("agentcode-catalog-tools-b");
    System.setProperty("agentcode.home", home.toString());
    Path firstScript = FakeMcpServer.write(first);
    Path secondScript = FakeMcpServer.write(second);
    Files.writeString(first.resolve(".mcp.json"), """
        { "mcpServers": { "alpha": { "command": "node", "args": ["%s"], "protocol": "content-length" } } }
        """.formatted(firstScript.toAbsolutePath()));
    Files.writeString(second.resolve(".mcp.json"), """
        { "mcpServers": { "beta": { "command": "node", "args": ["%s"], "protocol": "content-length" } } }
        """.formatted(secondScript.toAbsolutePath()));

    SessionMcpCatalog catalog = new SessionMcpCatalog(new ManagementStore());
    var firstTools = catalog.toolsFor(first).stream().map(tool -> tool.name()).collect(Collectors.toSet());
    var secondTools = catalog.toolsFor(second).stream().map(tool -> tool.name()).collect(Collectors.toSet());

    assertTrue(firstTools.contains("mcp_alpha_echo"), firstTools.toString());
    assertTrue(secondTools.contains("mcp_beta_echo"), secondTools.toString());
    assertTrue(firstTools.stream().noneMatch(name -> name.startsWith("mcp_beta_")), firstTools.toString());
  }
}
