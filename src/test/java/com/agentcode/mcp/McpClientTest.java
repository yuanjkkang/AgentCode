package com.agentcode.mcp;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpClientTest {
  @Test
  void writesAndReadsContentLengthFrames() throws Exception {
    String json = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}";
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    McpClient client = new McpClient(
        new McpServerConfig("server", "node", List.of(), "content-length"),
        new ByteArrayInputStream(("Content-Length: " + json.getBytes(StandardCharsets.UTF_8).length
            + "\r\n\r\n" + json).getBytes(StandardCharsets.UTF_8)),
        output);

    client.writeFrame(json);

    String written = output.toString(StandardCharsets.UTF_8);
    assertTrue(written.startsWith("Content-Length: "), written);
    assertTrue(written.endsWith(json), written);
    assertEquals(json, client.readFrame());
  }

  @Test
  void writesAndReadsNewlineJsonFrames() throws Exception {
    String json = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}";
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    McpClient client = new McpClient(
        new McpServerConfig("server", "node", List.of(), "newline-json"),
        new ByteArrayInputStream((json + "\n").getBytes(StandardCharsets.UTF_8)),
        output);

    client.writeFrame(json);

    assertEquals(json + "\n", output.toString(StandardCharsets.UTF_8));
    assertEquals(json, client.readFrame());
  }

  @Test
  void listToolsReadsReadOnlyHintAndDefaultsMissingToFalse() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-mcp-readonly-hint");
    Path script = FakeMcpServer.write(cwd);
    McpClient client = new McpClient(
        new McpServerConfig("demo", "node", List.of(script.toString()), "content-length"));
    try {
      List<McpToolSummary> tools = client.listTools();
      McpToolSummary echo = tools.stream().filter(tool -> "echo".equals(tool.name())).findFirst().orElseThrow();
      McpToolSummary peek = tools.stream().filter(tool -> "peek".equals(tool.name())).findFirst().orElseThrow();
      assertFalse(echo.readOnly(), tools.toString());
      assertTrue(peek.readOnly(), tools.toString());
    } finally {
      client.close();
    }
  }

  @Test
  void timesOutWhenServerStaysAliveAfterNonMcpOutput() throws Exception {
    Path script = writeHangAfterBanner("content-length");
    McpClient client = new McpClient(
        new McpServerConfig("hang", "node", List.of(script.toString()), "content-length"));
    try {
      Exception error = assertTimeoutPreemptively(Duration.ofSeconds(12),
          () -> assertThrows(Exception.class, client::listTools));
      assertTrue(error.getMessage().contains("Timed out"), error.getMessage());
    } finally {
      client.close();
    }
  }

  @Test
  void newlineJsonFailsFastWhenProcessExitsWithoutProtocolResponse() throws Exception {
    Path missing = Path.of("/tmp/agentcode-missing-mcp-script-t17b.js");
    McpClient client = new McpClient(
        new McpServerConfig("missing", "node", List.of(missing.toString()), "newline-json"));
    try {
      Exception error = assertTimeoutPreemptively(Duration.ofSeconds(3),
          () -> assertThrows(Exception.class, client::listTools));
      assertTrue(error.getMessage() != null && !error.getMessage().isBlank(), String.valueOf(error.getMessage()));
    } finally {
      client.close();
    }
  }

  private static Path writeHangAfterBanner(String ignoredProtocol) throws Exception {
    Path script = Files.createTempFile("agentcode-mcp-hang-", ".js");
    Files.writeString(script, """
        console.log('server starting');
        setInterval(() => {}, 1000);
        """);
    script.toFile().deleteOnExit();
    return script;
  }
}
