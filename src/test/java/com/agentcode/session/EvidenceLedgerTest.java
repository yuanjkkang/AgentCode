package com.agentcode.session;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidenceLedgerTest {
  @Test
  void t15ReadFileCountsAsBehaviorEvidence() throws Exception {
    Path cwd = workspace();
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, "src/a/Foo.java", EvidenceKind.READ);
    assertTrue(ledger.hasBehaviorEvidence(cwd, "src/a/Foo.java"));
  }

  @Test
  void t16SearchOnlyCannotSupportBehavior() throws Exception {
    Path cwd = workspace();
    Files.createDirectories(cwd.resolve("src/b"));
    Files.writeString(cwd.resolve("src/b/Bar.java"), "class Bar {}\n");
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, "src/b/Bar.java", EvidenceKind.SEARCH);
    String checked = EvidenceChecker.apply(
        "结论：Bar 已经完成。\n依据：src/b/Bar.java\n未知：无\n下一步：无",
        ledger, cwd, CheckContext.reading());
    assertTrue(checked.contains("未知路径"), checked);
    assertTrue(checked.contains("src/b/Bar.java"), checked);
  }

  @Test
  void t17UnreadCitedPathIsMarkedUnknown() throws Exception {
    Path cwd = workspace();
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    String checked = EvidenceChecker.apply(
        "结论：需要改 Bar。\n依据：src/b/Bar.java\n未知：无\n下一步：继续",
        ledger, cwd, CheckContext.reading());
    assertTrue(checked.contains("未知路径："), checked);
    assertTrue(checked.contains("- src/b/Bar.java"), checked);
    assertTrue(checked.contains("下一步：先读这些路径，或指定路径让我继续读。"), checked);
  }

  @Test
  void t18UnchangedReadStaysValidNextTurn() throws Exception {
    Path cwd = workspace();
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, "src/a/Foo.java", EvidenceKind.READ);
    assertTrue(ledger.hasBehaviorEvidence(cwd, "src/a/Foo.java"));
  }

  @Test
  void t19ChangedFileInvalidatesOldRead() throws Exception {
    Path cwd = workspace();
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, "src/a/Foo.java", EvidenceKind.READ);
    Files.writeString(cwd.resolve("src/a/Foo.java"), "class Foo { int x; }\n");
    assertFalse(ledger.hasBehaviorEvidence(cwd, "src/a/Foo.java"));
  }

  @Test
  void t20RestoreKeepsUnchangedEvidenceAndDropsCorruptFile() throws Exception {
    Path cwd = workspace();
    Path dir = Files.createTempDirectory("p9-evidence-dir");
    EvidenceLedger saved = EvidenceLedger.load(dir, "sess1", cwd);
    saved.record(cwd, "src/a/Foo.java", EvidenceKind.READ);
    saved.save();
    EvidenceLedger restored = EvidenceLedger.load(dir, "sess1", cwd);
    assertTrue(restored.hasBehaviorEvidence(cwd, "src/a/Foo.java"));

    Files.writeString(dir.resolve("broken.evidence.json"), "{not-json");
    EvidenceLedger corrupt = EvidenceLedger.load(dir, "broken", cwd);
    assertFalse(corrupt.hasBehaviorEvidence(cwd, "src/a/Foo.java"));
  }

  @Test
  void t21ForkCopiesThenDiverges() throws Exception {
    Path cwd = workspace();
    Path dir = Files.createTempDirectory("p9-fork-dir");
    EvidenceLedger parent = EvidenceLedger.load(dir, "parent", cwd);
    parent.record(cwd, "src/a/Foo.java", EvidenceKind.READ);
    parent.save();
    EvidenceLedger.fork(dir, "parent", "child", cwd);
    EvidenceLedger child = EvidenceLedger.load(dir, "child", cwd);
    assertTrue(child.hasBehaviorEvidence(cwd, "src/a/Foo.java"));
    Files.createDirectories(cwd.resolve("src/b"));
    Files.writeString(cwd.resolve("src/b/Bar.java"), "class Bar {}\n");
    child.record(cwd, "src/b/Bar.java", EvidenceKind.READ);
    child.save();
    EvidenceLedger parentAgain = EvidenceLedger.load(dir, "parent", cwd);
    assertFalse(parentAgain.hasBehaviorEvidence(cwd, "src/b/Bar.java"));
  }

  @Test
  void t22WorkspaceSwitchDropsOldEvidence() throws Exception {
    Path cwd = workspace();
    Path other = Files.createTempDirectory("p9-other-ws");
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, "src/a/Foo.java", EvidenceKind.READ);
    ledger.switchWorkspace(other);
    assertFalse(ledger.hasBehaviorEvidence(other, "src/a/Foo.java"));
  }

  @Test
  void searchHitCanStayAsLookHere() throws Exception {
    Path cwd = workspace();
    Files.createDirectories(cwd.resolve("src/b"));
    Files.writeString(cwd.resolve("src/b/Bar.java"), "class Bar {}\n");
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, "src/b/Bar.java", EvidenceKind.SEARCH);
    String checked = EvidenceChecker.apply(
        "结论：还不能确认行为。\n依据：先看这里 src/b/Bar.java\n未知：无\n下一步：先读该文件",
        ledger, cwd, CheckContext.reading());
    assertFalse(checked.contains("未知路径："), checked);
  }

  private static Path workspace() throws Exception {
    Path cwd = Files.createTempDirectory("p9-evidence");
    Path foo = cwd.resolve("src/a/Foo.java");
    Files.createDirectories(foo.getParent());
    Files.writeString(foo, "class Foo {}\n");
    return cwd;
  }
}
