package com.agentcode;

import com.agentcode.config.ConfigLoader;
import com.agentcode.config.RuntimeConfig;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigLoaderTest {
  /** 供更名测试在独立进程里读取当前配置中的 Key。 */
  public static void main(String[] args) {
    String token = new ConfigLoader().load().authToken();
    System.out.print(token == null ? "" : token);
  }

  @Test
  void writesUserSettingsThatCanBeLoaded() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    java.nio.file.Path home = Files.createTempDirectory("agentcode-config-home");
    try {
      System.setProperty("agentcode.home", home.toString());
      RuntimeConfig config = new RuntimeConfig(
          "claude-test",
          "https://example.test",
          "token",
          2048,
          2,
          900,
          200_000,
          true);

      ConfigLoader.writeUserSettings(config);

      RuntimeConfig loaded = new ConfigLoader().load();
      assertEquals("claude-test", loaded.model());
      assertEquals("https://example.test", loaded.baseUrl());
      assertEquals("token", loaded.authToken());
      assertEquals(2048, loaded.maxOutputTokens());
      assertEquals(2, loaded.maxRetries());
      assertEquals(900, loaded.modelTimeoutSeconds());
      assertEquals(com.agentcode.config.ModelProtocol.ANTHROPIC, loaded.protocol());
      assertEquals(false, loaded.openaiSupportsImages());
    } finally {
      if (previousHome == null) {
        System.clearProperty("agentcode.home");
      } else {
        System.setProperty("agentcode.home", previousHome);
      }
    }
  }

  @Test
  void missingProtocolStaysAnthropic() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    java.nio.file.Path home = Files.createTempDirectory("agentcode-config-protocol-home");
    try {
      System.setProperty("agentcode.home", home.toString());
      Files.writeString(home.resolve("settings.json"), """
          {"model":"claude-test","baseUrl":"https://example.test"}
          """);

      RuntimeConfig loaded = new ConfigLoader().load();
      assertEquals(com.agentcode.config.ModelProtocol.ANTHROPIC, loaded.protocol());
    } finally {
      if (previousHome == null) System.clearProperty("agentcode.home");
      else System.setProperty("agentcode.home", previousHome);
    }
  }

  @Test
  void unknownProtocolFailsClosed() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    java.nio.file.Path home = Files.createTempDirectory("agentcode-config-bad-protocol");
    try {
      System.setProperty("agentcode.home", home.toString());
      Files.writeString(home.resolve("settings.json"), """
          {"model":"claude-test","protocol":"gemini"}
          """);

      IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
          () -> new ConfigLoader().load());
      assertTrue(error.getMessage().contains("anthropic"));
    } finally {
      if (previousHome == null) {
        System.clearProperty("agentcode.home");
      } else {
        System.setProperty("agentcode.home", previousHome);
      }
    }
  }
}
