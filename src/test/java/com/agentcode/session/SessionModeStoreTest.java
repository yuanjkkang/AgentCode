package com.agentcode.session;

import com.agentcode.core.ChatMessage;
import com.agentcode.mode.AgentMode;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionModeStoreTest {
  @Test
  void missingModeEventRestoresAsAsk() throws Exception {
    var temp = Files.createTempDirectory("agentcode-session-mode-missing");
    var home = Files.createTempDirectory("agentcode-home-mode-missing");
    System.setProperty("agentcode.home", home.toString());
    SessionStore store = new SessionStore(temp);
    store.save("abc123", List.of(new ChatMessage.UserMessage("hello")), 0);

    assertEquals(AgentMode.ASK, store.loadMode("abc123").mode());
  }

  @Test
  void restoreDoesNotBringBackExpiredEditTurn() throws Exception {
    var temp = Files.createTempDirectory("agentcode-session-mode-edit");
    var home = Files.createTempDirectory("agentcode-home-mode-edit");
    System.setProperty("agentcode.home", home.toString());
    SessionStore store = new SessionStore(temp);
    store.save("abc123", List.of(new ChatMessage.UserMessage("hello")), 0);
    store.appendAgentMode("abc123", AgentMode.EDIT_TURN, AgentMode.ASK);

    assertEquals(AgentMode.ASK, store.loadMode("abc123").mode());
  }

  @Test
  void lastAgentModeWinsAndUnknownEventsAreIgnored() throws Exception {
    var temp = Files.createTempDirectory("agentcode-session-mode-last");
    var home = Files.createTempDirectory("agentcode-home-mode-last");
    System.setProperty("agentcode.home", home.toString());
    SessionStore store = new SessionStore(temp);
    store.save("abc123", List.of(new ChatMessage.UserMessage("hello")), 0);
    store.appendAgentMode("abc123", AgentMode.PLAN, AgentMode.ASK);
    store.appendAgentMode("abc123", AgentMode.READONLY, AgentMode.PLAN);

    SessionStore.ModeSnapshot snapshot = store.loadMode("abc123");
    assertEquals(AgentMode.READONLY, snapshot.mode());
    assertEquals(AgentMode.PLAN, snapshot.previousMode());
    assertEquals(1, store.load("abc123").size());
  }

  @Test
  void forkCopiesModeButExpiredEditTurnBecomesAsk() throws Exception {
    var temp = Files.createTempDirectory("agentcode-session-mode-fork");
    var home = Files.createTempDirectory("agentcode-home-mode-fork");
    System.setProperty("agentcode.home", home.toString());
    SessionStore store = new SessionStore(temp);
    store.save("parent", List.of(new ChatMessage.UserMessage("hello")), 0);
    store.appendAgentMode("parent", AgentMode.EDIT_TURN, AgentMode.ASK);
    store.createFork("child", "parent", 1, "parent_fork",
        List.of(new ChatMessage.UserMessage("hello")), 1);

    assertEquals(AgentMode.ASK, store.loadMode("child").mode());
  }
}
