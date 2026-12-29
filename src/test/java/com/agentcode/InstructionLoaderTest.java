package com.agentcode;

import com.agentcode.instructions.InstructionLoader;
import com.agentcode.memory.MemoryEntry;
import com.agentcode.memory.MemoryManager;
import com.agentcode.memory.MemoryType;
import com.agentcode.skills.SessionSkills;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstructionLoaderTest {
  @Test
  void loadIncludesAgentsMdInProductOrder() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-agents-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-agents-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-agents-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.createDirectories(userHome.resolve(".claude"));
      Files.writeString(userHome.resolve(".claude").resolve("CLAUDE.md"), "user instruction\n");
      Files.writeString(agentcodeHome.resolve("CLAUDE.md"), "app instruction\n");
      Files.writeString(project.resolve("AGENTS.md"), "root agents instruction\n");
      Files.writeString(project.resolve("CLAUDE.md"), "project instruction\n");
      Files.writeString(project.resolve("CLAUDE.local.md"), "local instruction\n");
      Files.createDirectories(project.resolve("services").resolve("pay"));
      Files.writeString(project.resolve("services").resolve("pay").resolve("AGENTS.md"),
          "nested agents instruction\n");

      var files = InstructionLoader.load(project);
      assertEquals(List.of(
          "user",
          "agentcode",
          "project-agents",
          "project",
          "project-local",
          "project-agents:services/pay/AGENTS.md"),
          files.stream().map(InstructionLoader.InstructionFile::label).toList());
      assertInOrder(InstructionLoader.systemPrompt(project, "ok"),
          "user instruction",
          "app instruction",
          "root agents instruction",
          "project instruction",
          "local instruction",
          "nested agents instruction");
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void leftoverLegacyNestedAgentsMdIsLoaded() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-legacy-agents-user");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-legacy-agents-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-legacy-agents-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.createDirectories(project.resolve(".codeauto"));
      Files.writeString(project.resolve(".codeauto").resolve("AGENTS.md"),
          "legacy nested agents instruction\n");

      var files = InstructionLoader.load(project);
      assertTrue(files.stream().anyMatch(file ->
          file.label().equals("project-agents:.codeauto/AGENTS.md")), files.toString());
      assertTrue(InstructionLoader.systemPrompt(project, "ok")
          .contains("legacy nested agents instruction"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void sameDirectoryClaudeMdOverridesAgentsMd() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-conflict-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-conflict-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-conflict-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.writeString(project.resolve("AGENTS.md"), "agents say use tabs\n");
      Files.writeString(project.resolve("CLAUDE.md"), "claude says use spaces\n");

      assertInOrder(InstructionLoader.systemPrompt(project, "ok"),
          "agents say use tabs",
          "claude says use spaces");
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void longClaudeMdIsNotTruncatedByAgentsBudget() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-long-claude-user");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-long-claude-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-long-claude-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      String marker = "UNIQUE_CLAUDE_TAIL_MARKER";
      Files.writeString(project.resolve("CLAUDE.md"), "x".repeat(20_000) + marker);

      String prompt = InstructionLoader.systemPrompt(project, "ok");
      assertTrue(prompt.contains(marker));
      assertFalse(prompt.contains("[AGENTS.md truncated to 4000 tokens]"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void agentsMdBudgetKeepsDeeperFilesAndMarksTruncation() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-agents-budget-user");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-agents-budget-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-agents-budget-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.writeString(project.resolve("AGENTS.md"), "ROOT_AGENTS " + "a".repeat(20_000));
      Files.createDirectories(project.resolve("services"));
      Files.writeString(project.resolve("services").resolve("AGENTS.md"), "NESTED_AGENTS_KEEP");

      String prompt = InstructionLoader.systemPrompt(project, "ok");
      assertTrue(prompt.contains("NESTED_AGENTS_KEEP"));
      assertTrue(prompt.contains("[AGENTS.md truncated to 4000 tokens]"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void invalidIgnoreFileOmitsProjectInstructionsWithoutManualReload() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-ignore-user");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-ignore-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-ignore-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.writeString(agentcodeHome.resolve("CLAUDE.md"), "user-level app instruction");
      Files.writeString(project.resolve("AGENTS.md"), "project agents secret");
      Files.writeString(project.resolve("CLAUDE.md"), "project claude secret");
      Files.writeString(project.resolve(".agentcodeignore"), "[\n");

      String prompt = InstructionLoader.systemPrompt(project, "ok");
      assertTrue(prompt.contains("user-level app instruction"));
      assertFalse(prompt.contains("project agents secret"));
      assertFalse(prompt.contains("project claude secret"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptIncludesInstructionsInSpecificityOrder() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-instruction-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.createDirectories(userHome.resolve(".claude"));
      Files.writeString(userHome.resolve(".claude").resolve("CLAUDE.md"), "user instruction\n");
      Files.writeString(agentcodeHome.resolve("CLAUDE.md"), "app instruction\n");
      Files.writeString(project.resolve("CLAUDE.md"), "project instruction\n");
      Files.writeString(project.resolve("CLAUDE.local.md"), "local instruction\n");

      String prompt = InstructionLoader.systemPrompt(project, "read-only");

      assertTrue(prompt.startsWith("You are AgentCode. Permissions: read-only"));
      assertInOrder(prompt,
          "user instruction",
          "app instruction",
          "project instruction",
          "local instruction");
      assertTrue(prompt.contains("<system-reminder>"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptStaysCompactWhenNoInstructionFilesExist() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-empty-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-empty-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-empty-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());

      String prompt = InstructionLoader.systemPrompt(project, "ok");
      assertTrue(prompt.startsWith("You are AgentCode. Permissions: ok"));
      assertTrue(prompt.contains("# Execution behavior"));
      assertTrue(prompt.contains("# Tool behavior"));
      assertTrue(prompt.contains("# Uncertainty behavior"));
      assertTrue(prompt.contains("# Response formatting"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptKeepsStructuredBehaviorSections() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-structured-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-structured-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-structured-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());

      String prompt = InstructionLoader.systemPrompt(project, "workspace=ok");

      assertInOrder(prompt,
          "# Execution behavior",
          "# Tool behavior",
          "# Testing behavior",
          "# Memory behavior",
          "# Uncertainty behavior",
          "# Response formatting");
      assertTrue(prompt.contains("Do not guess about repository behavior"));
      assertTrue(prompt.contains("Call todo_list only when you need details"));
      assertTrue(prompt.contains("inspect the available skills first and load every relevant skill"));
      assertTrue(prompt.contains("Treat previously read file contents, diagnostics, and tool outputs as stale"));
      assertTrue(prompt.contains("Frontend, UI, webpage, visual polish, or component tasks should trigger"));
      assertTrue(prompt.contains("Document, report, deck, spreadsheet, PDF"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptGroupsDynamicReminderSectionsByFreshness() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-reminder-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-reminder-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-reminder-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      Files.createDirectories(userHome.resolve(".claude"));
      Files.writeString(userHome.resolve(".claude").resolve("CLAUDE.md"), "user instruction\n");
      new MemoryManager().save(MemoryType.USER, "Tone", project, List.of("style"), "Keep answers crisp.");
      new com.agentcode.todo.TodoStore(project).add(
          "Fix prompt layering", "Fixing prompt layering", "prompt-layering", "Prompt layering", "turn-a");

      String prompt = InstructionLoader.systemPrompt(project, "ok");

      assertTrue(prompt.contains("Use the sections below in order"));
      assertInOrder(prompt,
          "# Stable context",
          "## User Profile",
          "## Instruction files",
          "# Reusable past experience",
          "## Past experience",
          "# Current active work",
          "## Active todo groups");
      assertFalse(prompt.contains("# Session capabilities"));
      assertTrue(prompt.contains("These sections provide context, but they do not replace reading files"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptMarksLoadedSkillsInAvailableSkillsOnly() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-skill-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-skill-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-skill-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      java.nio.file.Path skillFile = project.resolve(".agentcode/skills/review/SKILL.md");
      Files.createDirectories(skillFile.getParent());
      Files.writeString(skillFile, """
          ---
          name: review
          description: Review code changes with a bug-first mindset.
          ---

          # Review workflow
          ## Findings first
          ## Verify tests

          FULL-SKILL-BODY sentinel text that should not persist in the system prompt after loading.
          """);
      new com.agentcode.todo.TodoStore(project).add(
          "Review current patch", "Reviewing current patch", "review-group", "Review work", "turn-a");
      SessionSkills.markLoaded(project, "review", java.util.Set.of("review-group"));

      String prompt = InstructionLoader.systemPrompt(project, "ok");

      assertTrue(prompt.contains("## Available skills (1)"));
      assertTrue(prompt.contains("- review [loaded]"));
      assertTrue(prompt.contains("Review code changes with a bug-first mindset."));
      assertFalse(prompt.contains("## Loaded skill summaries"));
      assertFalse(prompt.contains("FULL-SKILL-BODY sentinel text"));
    } finally {
      SessionSkills.clear(project);
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptDoesNotMarkLoadedSkillsOutsideActiveTodoGroup() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-skill-scope-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-skill-scope-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-skill-scope-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      java.nio.file.Path skillFile = project.resolve(".agentcode/skills/review/SKILL.md");
      Files.createDirectories(skillFile.getParent());
      Files.writeString(skillFile, """
          ---
          name: review
          description: Review code changes with a bug-first mindset.
          ---
          """);
      var store = new com.agentcode.todo.TodoStore(project);
      var oldGroupItem = store.add("Old review task", "Reviewing old task",
          "old-group", "Old group", "turn-a");
      store.update(oldGroupItem.id(), "completed", null);
      store.add("New task", "Working on new task", "new-group", "New group", "turn-b");
      SessionSkills.markLoaded(project, "review", java.util.Set.of("old-group"));

      String prompt = InstructionLoader.systemPrompt(project, "ok");

      assertTrue(prompt.contains("## Available skills (1)"));
      assertFalse(prompt.contains("- review [loaded]"));
      assertTrue(prompt.contains("- review"));
    } finally {
      SessionSkills.clear(project);
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptIncludesUserProfile() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-memory-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-memory-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-memory-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      // USER type → goes to user-profile.md (profileStore=true)
      new MemoryManager().save(MemoryType.USER, "Code style", project,
          List.of("style"), "Always use tabs for indentation.");

      String prompt = InstructionLoader.systemPrompt(project, "ok");

      assertTrue(prompt.contains("User Profile"));
      assertTrue(prompt.contains("Code style"));
      assertTrue(prompt.contains("Always use tabs for indentation"));
      // Old "Relevant persistent memories" section is gone — everything is in User Profile
      assertFalse(prompt.contains("Relevant persistent memories"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptOmitsUserProfileWhenEmpty() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-stale-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-stale-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-stale-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      // No user profile saved — prompt should not contain User Profile or Relevant memories sections

      String prompt = InstructionLoader.systemPrompt(project, "ok");

      assertFalse(prompt.contains("User Profile"));
      assertFalse(prompt.contains("Relevant persistent memories"));
      // Base prompt should still be intact
      assertTrue(prompt.startsWith("You are AgentCode. Permissions: ok"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void pastExperienceSectionPointsToProjectDirs() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-bullet-quota-user");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-bullet-quota-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-bullet-quota-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      MemoryManager memoryManager = new MemoryManager();

      // Save a user preference to trigger the <system-reminder> block
      memoryManager.save(MemoryType.USER, "Test preference", project,
          List.of("test"), "Test content.");

      String prompt = InstructionLoader.systemPrompt(project, "ok");

      // User profile section should exist
      assertTrue(prompt.contains("User Profile"));
      // Past experience section should point to bullets/ and reflections/ dirs
      assertTrue(prompt.contains("Past experience"));
      assertTrue(prompt.contains(project.resolve(".agentcode/bullets").normalize().toString()));
      assertTrue(prompt.contains(project.resolve(".agentcode/reflections").normalize().toString()));
      assertTrue(prompt.contains(project.resolve(".agentcode/reflection-summaries").normalize().toString()));
      assertTrue(prompt.contains("use read_file on that relative file"));
      assertTrue(prompt.contains("[bullet:<id>]"));
      // Old sections should NOT appear
      assertFalse(prompt.contains("ACE Playbook"));
      assertFalse(prompt.contains("Relevant persistent memories"));

      // Cleanup
      for (var entry : memoryManager.list()) {
        memoryManager.delete(entry.id());
      }
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptPlacesActiveTodoGroupsAfterPastExperience() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-order-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-order-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-order-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      new com.agentcode.todo.TodoStore(project).add(
          "Fix cache behavior", "正在修复缓存行为", "cache-fix", "Cache fix", "turn-a");

      String prompt = InstructionLoader.systemPrompt(project, "ok");
      assertInOrder(prompt, "# Past experience", "# Active todo groups");
      assertTrue(prompt.contains("[groupId=cache-fix]"));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptLimitsBulletIndexVolume() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-bullet-limit-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-bullet-limit-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-bullet-limit-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      MemoryManager manager = new MemoryManager();
      manager.save(MemoryType.USER, "Profile", project, List.of("style"), "Keep replies concise.");

      MemoryManager bulletManager = new MemoryManager(project.resolve(".agentcode/bullets"));
      Instant now = Instant.now();
      for (int i = 0; i < 20; i++) {
        MemoryEntry entry = new MemoryEntry(
            "bullet-" + i,
            MemoryType.PROJECT,
            "Bullet " + i,
            project.toString(),
            List.of("reflection", "auto", "tag" + i),
            now,
            now.plusSeconds(i),
            "Lesson " + i,
            project.resolve(".agentcode/bullets/bullet-" + i + ".md"),
            "tip-" + i,
            20 - i,
            i / 3,
            "common_mistakes");
        bulletManager.overwrite(entry);
      }

      String prompt = InstructionLoader.systemPrompt(project, "ok");
      long bulletLines = prompt.lines().filter(line -> line.startsWith("- [bullet:")).count();
      assertTrue(bulletLines <= 10);
      assertTrue(prompt.contains("(up "));
      assertTrue(prompt.contains(", support "));
      assertTrue(prompt.contains("tags="));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void systemPromptMixesHotRelevantAndExplorationBullets() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-bullet-mix-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-bullet-mix-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-bullet-mix-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      new com.agentcode.todo.TodoStore(project).add("Fix cache invalidation", "正在修复缓存失效");

      MemoryManager bulletManager = new MemoryManager(project.resolve(".agentcode/bullets"));
      Instant now = Instant.now();
      bulletManager.overwrite(new MemoryEntry(
          "hot-bullet",
          MemoryType.PROJECT,
          "Run tests before claiming success",
          project.toString(),
          List.of("reflection", "auto", "testing"),
          now,
          now,
          "Always run mvn test before declaring success.",
          project.resolve(".agentcode/bullets/hot-bullet.md"),
          "tip-hot",
          4,
          0,
          "common_mistakes",
          "hot",
          0,
          0,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          now,
          Instant.EPOCH));
      bulletManager.overwrite(new MemoryEntry(
          "relevant-bullet",
          MemoryType.PROJECT,
          "Check cache invalidation paths",
          project.toString(),
          List.of("reflection", "auto", "cache"),
          now,
          now,
          "Verify cache invalidation paths before restarting the service.",
          project.resolve(".agentcode/bullets/relevant-bullet.md"),
          "tip-cache",
          0,
          0,
          "common_mistakes",
          "warm",
          0,
          0,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH));
      Files.createDirectories(project.resolve(".agentcode/reflection-summaries"));
      Files.writeString(
          project.resolve(".agentcode/reflection-summaries").resolve("tip-cache.md"),
          "# summary\n");
      bulletManager.overwrite(new MemoryEntry(
          "exploration-bullet",
          MemoryType.PROJECT,
          "Review import ordering once before build",
          project.toString(),
          List.of("reflection", "auto", "imports"),
          now,
          now.minusSeconds(60),
          "Review import ordering once before the next build.",
          project.resolve(".agentcode/bullets/exploration-bullet.md"),
          "tip-explore",
          0,
          0,
          "common_mistakes",
          "warm",
          0,
          0,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH));
      bulletManager.overwrite(new MemoryEntry(
          "cold-bullet",
          MemoryType.PROJECT,
          "Outdated lesson",
          project.toString(),
          List.of("reflection", "auto", "legacy"),
          now,
          now,
          "This lesson is outdated and should stay cold.",
          project.resolve(".agentcode/bullets/cold-bullet.md"),
          "tip-cold",
          0,
          3,
          "common_mistakes",
          "cold",
          0,
          0,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          now));

      String prompt = InstructionLoader.systemPrompt(project, "ok");
      assertTrue(prompt.contains("Run tests before claiming success"));
      assertTrue(prompt.contains("Check cache invalidation paths"));
      assertTrue(prompt.contains("Review import ordering once before build"));
      assertTrue(prompt.contains("summaryPath=.agentcode/reflection-summaries/tip-cache.md"));
      assertFalse(prompt.contains("Outdated lesson"));

      var reloaded = bulletManager.list().stream()
          .filter(entry -> entry.bulletId().equals("tip-cache") || entry.bulletId().equals("tip-explore"))
          .toList();
      assertTrue(reloaded.stream().allMatch(entry -> entry.retrieveCount() >= 1));
      assertTrue(reloaded.stream().allMatch(entry -> !entry.lastInjectedAt().equals(Instant.EPOCH)));
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }

  @Test
  void relevantBulletWithSummaryGetsSlightPriority() throws Exception {
    String previousHome = System.getProperty("agentcode.home");
    String previousUserHome = System.getProperty("user.home");
    java.nio.file.Path userHome = Files.createTempDirectory("agentcode-bullet-summary-priority-user-home");
    java.nio.file.Path agentcodeHome = Files.createTempDirectory("agentcode-bullet-summary-priority-home");
    java.nio.file.Path project = Files.createTempDirectory("agentcode-bullet-summary-priority-project");
    try {
      System.setProperty("user.home", userHome.toString());
      System.setProperty("agentcode.home", agentcodeHome.toString());
      new com.agentcode.todo.TodoStore(project).add("Fix cache invalidation", "修复 cache invalidation 问题");

      MemoryManager bulletManager = new MemoryManager(project.resolve(".agentcode/bullets"));
      Instant now = Instant.now();
      bulletManager.overwrite(new MemoryEntry(
          "summary-bullet",
          MemoryType.PROJECT,
          "Check cache invalidation paths",
          project.toString(),
          List.of("reflection", "auto", "cache"),
          now,
          now.minusSeconds(30),
          "Verify cache invalidation paths before restarting the service.",
          project.resolve(".agentcode/bullets/summary-bullet.md"),
          "tip-cache-summary",
          0,
          0,
          "common_mistakes",
          "warm",
          0,
          0,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH));
      bulletManager.overwrite(new MemoryEntry(
          "plain-bullet",
          MemoryType.PROJECT,
          "Review cache invalidation logic",
          project.toString(),
          List.of("reflection", "auto", "cache"),
          now,
          now,
          "Review cache invalidation logic before restarting the service.",
          project.resolve(".agentcode/bullets/plain-bullet.md"),
          "tip-cache-plain",
          0,
          0,
          "common_mistakes",
          "warm",
          0,
          0,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH,
          Instant.EPOCH));
      Files.createDirectories(project.resolve(".agentcode/reflection-summaries"));
      Files.writeString(
          project.resolve(".agentcode/reflection-summaries").resolve("tip-cache-summary.md"),
          "# summary\n");

      String prompt = InstructionLoader.systemPrompt(project, "ok");
      int summaryIndex = prompt.indexOf("[bullet:tip-cache-summary]");
      int plainIndex = prompt.indexOf("[bullet:tip-cache-plain]");
      assertTrue(summaryIndex >= 0);
      assertTrue(plainIndex >= 0);
      assertTrue(summaryIndex < plainIndex, "summary-backed relevant bullet should appear first");
    } finally {
      restoreProperty("agentcode.home", previousHome);
      restoreProperty("user.home", previousUserHome);
    }
  }


  private static void assertInOrder(String haystack, String... needles) {
    int cursor = -1;
    for (String needle : needles) {
      int next = haystack.indexOf(needle, cursor + 1);
      assertTrue(next > cursor, "Expected " + needle + " after index " + cursor);
      cursor = next;
    }
  }

  private static void restoreProperty(String key, String value) {
    if (value == null) {
      System.clearProperty(key);
    } else {
      System.setProperty(key, value);
    }
  }
}
