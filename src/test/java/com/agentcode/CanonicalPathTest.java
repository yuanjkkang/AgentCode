package com.agentcode;

import com.agentcode.fs.CanonicalPath;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanonicalPathTest {
  @Test
  void resolvesSymlinkedTempDirectoryToTheSameRealPath() throws Exception {
    Path temp = Files.createTempDirectory("agentcode-canonical-path");
    Path unresolved = temp.toAbsolutePath().normalize();
    Path resolved = CanonicalPath.resolve(temp);

    assertEquals(unresolved.toRealPath(), resolved);
    assertTrue(resolved.startsWith(CanonicalPath.resolve(temp.getParent())));
  }

  @Test
  void resolvesMissingChildAgainstRealParent() throws Exception {
    Path temp = Files.createTempDirectory("agentcode-canonical-missing");
    Path missing = temp.resolve("notes.md");

    assertEquals(temp.toRealPath().resolve("notes.md"), CanonicalPath.resolve(missing));
  }

  @Test
  void resolvesMissingNestedChildAgainstNearestExistingAncestor() throws Exception {
    Path temp = Files.createTempDirectory("agentcode-canonical-nested");
    Path missing = temp.resolve("src").resolve("Main.java");

    assertEquals(temp.toRealPath().resolve("src").resolve("Main.java"), CanonicalPath.resolve(missing));
  }
}
