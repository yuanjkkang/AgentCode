package com.agentcode.tool;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionEditTrackerTest {
  @Test
  void resumeLoadsEditedPathsAndForkStartsEmpty() throws Exception {
    Path dir = Files.createTempDirectory("agentcode-edits");
    SessionEditTracker first = SessionEditTracker.load(dir, "sess-a");
    first.record("src/Late.java");
    first.record("src/Late.java");

    SessionEditTracker resumed = SessionEditTracker.load(dir, "sess-a");
    assertEquals(java.util.List.of("src/Late.java"), resumed.paths());

    SessionEditTracker forked = SessionEditTracker.load(dir, "sess-b");
    assertTrue(forked.paths().isEmpty());
  }
}
