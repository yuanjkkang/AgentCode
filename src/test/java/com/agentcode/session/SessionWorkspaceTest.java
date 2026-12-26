package com.agentcode.session;

import com.agentcode.fs.CanonicalPath;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionWorkspaceTest {
  @Test
  void missingWorktreeFallsBackToProjectDirectory() throws Exception {
    Path project = Files.createTempDirectory("agentcode-session-workspace");
    SessionStore.SessionSummary summary = new SessionStore.SessionSummary("abc", "title", "now");

    Path resolved = SessionWorkspace.resolve(project, summary);

    assertEquals(CanonicalPath.resolve(project), resolved);
  }
}
