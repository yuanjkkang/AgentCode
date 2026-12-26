package com.agentcode.context;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepoMapRankTest {
  @Test
  void overBudgetMapKeepsLateTypeNamedInTheTask() throws Exception {
    Path cwd = crowdedWorkspace("agentcode-repomap-rank");

    RepoMapService service = new RepoMapService();
    RepoMapSnapshot plain = service.snapshot(cwd);
    assertTrue(plain.truncated(), plain.text());
    assertFalse(plain.taskTrimmed());
    assertFalse(plain.text().contains("已按当前任务裁剪"), plain.text());
    assertFalse(plain.text().contains("ZzLateType"), plain.text());

    RepoMapSnapshot ranked = service.snapshot(cwd, new RepoMapRankHint("请修改 ZzLateType", List.of()));
    assertTrue(ranked.truncated(), ranked.text());
    assertTrue(ranked.taskTrimmed(), ranked.text());
    assertTrue(ranked.text().contains("ZzLateType"), ranked.text());
    assertTrue(ranked.text().contains("[repo map truncated]"), ranked.text());
    assertTrue(ranked.text().contains("已按当前任务裁剪"), ranked.text());
    assertFalse(ranked.text().contains("SECRET_TOKEN"), ranked.text());
  }

  @Test
  void overBudgetMapKeepsSessionEditedFile() throws Exception {
    Path cwd = crowdedWorkspace("agentcode-repomap-edited");
    RepoMapSnapshot ranked = new RepoMapService()
        .snapshot(cwd, new RepoMapRankHint("", List.of("ZzLateType.java")));

    assertTrue(ranked.truncated(), ranked.text());
    assertTrue(ranked.taskTrimmed(), ranked.text());
    assertTrue(ranked.text().contains("ZzLateType"), ranked.text());
  }

  @Test
  void cacheMissesWhenHintChanges() throws Exception {
    Path cwd = crowdedWorkspace("agentcode-repomap-cache");
    RepoMapService service = new RepoMapService();
    RepoMapSnapshot first = service.snapshot(cwd, new RepoMapRankHint("改 Type00", List.of()));
    RepoMapSnapshot second = service.snapshot(cwd, new RepoMapRankHint("请修改 ZzLateType", List.of()));

    assertTrue(first.text().contains("Type00"), first.text());
    assertTrue(second.text().contains("ZzLateType"), second.text());
    assertFalse(second.text().equals(first.text()));
  }

  @Test
  void smallRepoDoesNotMarkTaskTrim() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-repomap-small");
    Files.writeString(cwd.resolve("Greeter.java"), """
        public class Greeter {
          public String greet() { return "hi"; }
        }
        """);

    RepoMapSnapshot snapshot = new RepoMapService()
        .snapshot(cwd, new RepoMapRankHint("改 Greeter", List.of()));

    assertFalse(snapshot.truncated(), snapshot.text());
    assertFalse(snapshot.taskTrimmed(), snapshot.text());
    assertFalse(snapshot.text().contains("已按当前任务裁剪"), snapshot.text());
    assertTrue(snapshot.text().contains("Greeter"), snapshot.text());
  }

  private static Path crowdedWorkspace(String prefix) throws Exception {
    Path cwd = Files.createTempDirectory(prefix);
    for (int i = 0; i < 400; i++) {
      String name = "Type%03d".formatted(i);
      Files.writeString(cwd.resolve(name + ".java"), """
          public class %s {
            public String value() { return "%s"; }
          }
          """.formatted(name, name));
    }
    Files.writeString(cwd.resolve("ZzLateType.java"), """
        public class ZzLateType {
          public String late() { return "late"; }
        }
        """);
    Files.writeString(cwd.resolve(".env"), "SECRET_TOKEN=abc");
    return cwd;
  }
}
