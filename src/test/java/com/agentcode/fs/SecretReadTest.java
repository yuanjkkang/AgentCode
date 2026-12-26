package com.agentcode.fs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.tool.ToolContext;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretReadTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void npmrcWithoutAuthCanBeReadOnceAfterConsent() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-secret-read-allow");
    Files.writeString(cwd.resolve(".npmrc"), "registry=https://registry.example.test\n");
    AtomicInteger asks = new AtomicInteger();
    SecretReadPrompt prompt = request -> asks.incrementAndGet() == 1
        ? SecretReadDecision.allow()
        : SecretReadDecision.deny();

    var tools = DefaultTools.create();
    var context = new ToolContext(cwd, new PermissionManager(cwd)).withSecretReadPrompt(prompt);
    var first = tools.execute("read_file", MAPPER.createObjectNode().put("path", ".npmrc"), context);
    var second = tools.execute("read_file", MAPPER.createObjectNode().put("path", ".npmrc"), context);

    assertTrue(first.ok(), first.output());
    assertTrue(first.output().contains("registry=https://registry.example.test"), first.output());
    assertTrue(first.output().contains("内容将进入对话"), first.output());
    assertTrue(asks.get() == 2);
    assertFalse(second.ok(), second.output());
    assertFalse(second.output().contains("registry.example.test"), second.output());
  }

  @Test
  void npmrcWithoutPromptIsDenied() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-secret-read-default");
    Files.writeString(cwd.resolve(".npmrc"), "registry=https://registry.example.test\n");

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", ".npmrc"),
        new ToolContext(cwd, new PermissionManager(cwd)));

    assertFalse(result.ok(), result.output());
    assertFalse(result.output().contains("registry.example.test"), result.output());
  }

  @Test
  void npmrcWithAuthTokenIsDeniedWithoutAsking() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-secret-read-deny");
    Files.writeString(cwd.resolve(".npmrc"), "//registry.example.test/:_authToken=fake-token\n");
    AtomicInteger asks = new AtomicInteger();
    SecretReadPrompt prompt = request -> {
      asks.incrementAndGet();
      return SecretReadDecision.allow();
    };

    var result = DefaultTools.create().execute("read_file",
        MAPPER.createObjectNode().put("path", ".npmrc"),
        new ToolContext(cwd, new PermissionManager(cwd)).withSecretReadPrompt(prompt));

    assertFalse(result.ok(), result.output());
    assertFalse(result.output().contains("fake-token"), result.output());
    assertTrue(asks.get() == 0);
  }
}
