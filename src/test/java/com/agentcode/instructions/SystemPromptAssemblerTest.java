package com.agentcode.instructions;

import com.agentcode.context.RepoMapService;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemPromptAssemblerTest {
  @Test
  void assembleIncludesRepoMapForJavaWorkspace() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    Path userHome = Files.createTempDirectory("agentcode-asm-map-user");
    Path agentcodeHome = Files.createTempDirectory("agentcode-asm-map-home");
    Path project = Files.createTempDirectory("agentcode-asm-map-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Path source = project.resolve("Greeter.java");
      Files.writeString(source, """
          package com.demo;
          public class Greeter {
            public String greet(String name) { return name; }
          }
          """);

      String prompt = new SystemPromptAssembler(new RepoMapService()).assemble(project, "ok");
      assertTrue(prompt.contains("Repository map"));
      assertTrue(prompt.contains("Greeter"));
      assertTrue(prompt.contains("greet"));
      int mapAt = prompt.indexOf("## Repository map");
      int experienceAt = prompt.indexOf("# Reusable past experience");
      assertTrue(mapAt >= 0 && experienceAt > mapAt, prompt);
    } finally {
      restore("agentcode.home", previousHome);
      restore("user.home", previousUserHome);
    }
  }

  @Test
  void assembleContinuesWhenRepoMapFails() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    Path userHome = Files.createTempDirectory("agentcode-asm-fail-user");
    Path agentcodeHome = Files.createTempDirectory("agentcode-asm-fail-home");
    Path project = Files.createTempDirectory("agentcode-asm-fail-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.writeString(project.resolve(".agentcodeignore"), "[\n");
      Files.writeString(project.resolve("CLAUDE.md"), "should stay hidden");

      String prompt = new SystemPromptAssembler(new RepoMapService()).assemble(project, "ok");
      assertTrue(prompt.startsWith("You are AgentCode."));
      assertFalse(prompt.contains("Repository map"));
    } finally {
      restore("agentcode.home", previousHome);
      restore("user.home", previousUserHome);
    }
  }

  @Test
  void assembleAppendsNextTurnStrategyWhenSnapshotIsActive() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    Path userHome = Files.createTempDirectory("agentcode-asm-strategy-user");
    Path agentcodeHome = Files.createTempDirectory("agentcode-asm-strategy-home");
    Path project = Files.createTempDirectory("agentcode-asm-strategy-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      var assembler = new SystemPromptAssembler(new RepoMapService());

      String plain = assembler.assemble(project, "ok");
      String withStrategy = assembler.assemble(project, "ok",
          new com.agentcode.evaluation.StrategySnapshot(true, true));

      assertFalse(plain.contains("Next-turn strategy"));
      assertTrue(withStrategy.contains("## Next-turn strategy"), withStrategy);
      assertTrue(withStrategy.contains("先核对相关文件和最近命令输出"), withStrategy);
      assertTrue(withStrategy.contains("建议收窄当前任务"), withStrategy);
    } finally {
      restore("agentcode.home", previousHome);
      restore("user.home", previousUserHome);
    }
  }

  @Test
  void assembleOmitsProjectInstructionsWhenIgnoreFileIsInvalid() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    Path userHome = Files.createTempDirectory("agentcode-asm-user");
    Path agentcodeHome = Files.createTempDirectory("agentcode-asm-home");
    Path project = Files.createTempDirectory("agentcode-asm-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.writeString(agentcodeHome.resolve("CLAUDE.md"), "assembler user instruction");
      Files.writeString(project.resolve("AGENTS.md"), "assembler project agents");
      Files.writeString(project.resolve("CLAUDE.md"), "assembler project claude");
      Files.writeString(project.resolve(".agentcodeignore"), "[\n");

      String prompt = new SystemPromptAssembler(new RepoMapService()).assemble(project, "ok");
      assertTrue(prompt.contains("assembler user instruction"));
      assertFalse(prompt.contains("assembler project agents"));
      assertFalse(prompt.contains("assembler project claude"));
    } finally {
      restore("agentcode.home", previousHome);
      restore("user.home", previousUserHome);
    }
  }

  private static void restore(String key, String value) {
    if (value == null) System.clearProperty(key);
    else System.setProperty(key, value);
  }
}
