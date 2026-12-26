package com.agentcode;

import com.agentcode.cli.AgentCodeCli;
import java.nio.charset.Charset;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class AgentCodeCliEncodingTest {
  @Test
  void stdinCharsetCanBeOverriddenBySystemProperty() {
    String previous = System.getProperty("agentcode.cli.charset");
    try {
      System.setProperty("agentcode.cli.charset", "UTF-8");

      assertEquals(Charset.forName("UTF-8"), AgentCodeCli.stdinCharset());
    } finally {
      if (previous == null) {
        System.clearProperty("agentcode.cli.charset");
      } else {
        System.setProperty("agentcode.cli.charset", previous);
      }
    }
  }

  @Test
  void stdinCharsetAlwaysHasFallback() {
    String previous = System.getProperty("agentcode.cli.charset");
    try {
      System.setProperty("agentcode.cli.charset", "not-a-real-charset");

      assertNotNull(AgentCodeCli.stdinCharset());
    } finally {
      if (previous == null) {
        System.clearProperty("agentcode.cli.charset");
      } else {
        System.setProperty("agentcode.cli.charset", previous);
      }
    }
  }

  @Test
  void bundledBinDirectoryResolvesToProjectRoot() throws Exception {
    java.nio.file.Path project = Files.createTempDirectory("agentcode-cli-project");
    Files.createDirectories(project.resolve("bin"));
    Files.createDirectories(project.resolve("src").resolve("main").resolve("java").resolve("com").resolve("agentcode"));
    Files.writeString(project.resolve("pom.xml"), "<project />");

    assertEquals(com.agentcode.fs.CanonicalPath.resolve(project),
        AgentCodeCli.projectRootForBundledBin(project.resolve("bin")));
  }
}
