package com.agentcode.session;

import com.agentcode.fs.CanonicalPath;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidencePathNormalizationTest {
  private static final String RELATIVE = "src/a/SessionStore.java";
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @TempDir Path temp;
  private Path cwd;
  private Path dir;
  private String absolute;

  @BeforeEach
  void setUp() throws Exception {
    cwd = Files.createDirectories(temp.resolve("ws"));
    dir = Files.createDirectories(temp.resolve("sessions"));
    Files.createDirectories(cwd.resolve("src/a"));
    Files.writeString(cwd.resolve(RELATIVE), "class SessionStore {}\n");
    absolute = cwd.resolve(RELATIVE).toString();
  }

  @Test
  void t1AbsolutePathIsStoredAsWorkspaceRelative() throws Exception {
    EvidenceLedger ledger = EvidenceLedger.load(dir, "s1", cwd);
    ledger.record(cwd, absolute, EvidenceKind.READ);
    ledger.record(cwd, "./" + RELATIVE, EvidenceKind.READ);
    var records = MAPPER.readTree(dir.resolve("s1.evidence.json").toFile()).path("records");
    assertEquals(1, records.size());
    assertEquals(RELATIVE, records.get(0).path("path").asText());
    assertTrue(ledger.knowsPath(absolute));
    ledger.invalidatePath(cwd, absolute);
    assertFalse(ledger.hasAnyValid(cwd, RELATIVE));
  }

  @Test
  void t2AnySpellingOfReadFilePassesCheck() {
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, absolute, EvidenceKind.READ);
    for (String spelling : List.of(RELATIVE, absolute, "./" + RELATIVE, "src\\a\\SessionStore.java",
        CanonicalPath.resolve(cwd).resolve(RELATIVE).toString())) {
      String answer = "结论：负责保存会话。\n依据：`" + spelling + "`";
      assertEquals(answer, EvidenceChecker.apply(answer, ledger, cwd, CheckContext.reading()));
    }
  }

  @Test
  void lookHereStillWorksWhenSpellingDiffers() {
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, RELATIVE, EvidenceKind.SEARCH);
    String answer = "结论：先看这里 src\\a\\SessionStore.java";
    assertEquals(answer, EvidenceChecker.apply(answer, ledger, cwd, CheckContext.reading()));
  }

  @Test
  void t3UnreadFileIsMarkedUnknownOnce() throws Exception {
    Files.writeString(cwd.resolve("src/a/Other.java"), "class Other {}\n");
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, absolute, EvidenceKind.READ);
    String checked = EvidenceChecker.apply(
        "依据：" + RELATIVE + "、" + cwd.resolve("src/a/Other.java") + " 和 src/a/Other.java",
        ledger, cwd, CheckContext.reading());
    String block = checked.substring(checked.indexOf(EvidenceChecker.UNKNOWN_HEADER));
    assertEquals(EvidenceChecker.UNKNOWN_HEADER + "\n- src/a/Other.java\n" + EvidenceChecker.UNKNOWN_NEXT, block);
  }

  @Test
  void t4ChangedFileInvalidatesRead() throws Exception {
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, absolute, EvidenceKind.READ);
    assertTrue(ledger.hasBehaviorEvidence(cwd, RELATIVE));
    Files.writeString(cwd.resolve(RELATIVE), "class SessionStore { int x; }\n");
    assertFalse(ledger.hasBehaviorEvidence(cwd, RELATIVE));
  }

  @Test
  void t5LegacyAbsolutePathSurvivesRestore() throws Exception {
    writeLegacy(absolute, EvidenceLedger.fingerprint(cwd, RELATIVE));
    EvidenceLedger restored = EvidenceLedger.load(dir, "old", cwd);
    assertTrue(restored.hasBehaviorEvidence(cwd, RELATIVE));
  }

  @Test
  void t6LegacyPathThatNoLongerMatchesIsDropped() throws Exception {
    writeLegacy("a/SessionStore.java", "");
    EvidenceLedger restored = EvidenceLedger.load(dir, "old", cwd);
    assertFalse(restored.knowsPath("a/SessionStore.java"));
    String checked = EvidenceChecker.apply("依据：a/SessionStore.java", restored, cwd, CheckContext.reading());
    assertTrue(checked.contains("- a/SessionStore.java"), checked);
  }

  @Test
  void t7OutsidePathIsNotRecorded() throws Exception {
    Path outside = Files.writeString(temp.resolve("Outside.java"), "class Outside {}\n");
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, outside.toString(), EvidenceKind.READ);
    ledger.record(cwd, "../Outside.java", EvidenceKind.READ);
    assertFalse(ledger.knowsPath(outside.toString()));
    assertFalse(ledger.knowsPath("../Outside.java"));
    String checked = EvidenceChecker.apply("依据：" + outside, ledger, cwd, CheckContext.reading());
    assertTrue(checked.contains(EvidenceChecker.UNKNOWN_HEADER), checked);
  }

  @Test
  void exploreUnfinishedScopeComparesNormalizedPaths() {
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.recordExploreReads(cwd, List.of(absolute), List.of("src/a"));
    assertFalse(ledger.hasBehaviorEvidence(cwd, absolute));
  }

  @Test
  void t23SwitchingWorkspaceDropsOldEvidence() throws Exception {
    Path other = Files.createDirectories(temp.resolve("other/src/a")).getParent().getParent();
    Files.writeString(other.resolve(RELATIVE), "class SessionStore {}\n");
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, absolute, EvidenceKind.READ);
    ledger.switchWorkspace(other);
    assertFalse(ledger.hasBehaviorEvidence(other, RELATIVE));
    assertFalse(ledger.hasBehaviorEvidence(other, absolute));
  }

  private void writeLegacy(String path, String fingerprint) throws Exception {
    ObjectNode root = MAPPER.createObjectNode().put("workspace", CanonicalPath.resolve(cwd).toString());
    root.putArray("records").addObject().put("path", path).put("kind", "READ").put("fingerprint", fingerprint);
    Files.writeString(dir.resolve("old.evidence.json"), root.toString());
  }
}
