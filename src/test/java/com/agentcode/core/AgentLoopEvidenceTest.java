package com.agentcode.core;

import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.session.EvidenceLedger;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopEvidenceTest {
  @Test
  void t23ExploreReadBecomesExploreEvidence() throws Exception {
    Path cwd = sample();
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.recordExploreReads(cwd, List.of("src/a/Foo.java"), List.of());
    assertTrue(ledger.hasBehaviorEvidence(cwd, "src/a/Foo.java"));
    ledger.recordExploreReads(cwd, List.of("src/a/Foo.java"), List.of("src/a"));
    EvidenceLedger failed = EvidenceLedger.inMemory(cwd);
    failed.recordExploreReads(cwd, List.of("src/a/Foo.java"), List.of("src/a"));
    assertFalse(failed.hasBehaviorEvidence(cwd, "src/a/Foo.java"));
  }

  @Test
  void t24DailyWriteReportDoesNotMarkWrittenPathUnknown() throws Exception {
    Path cwd = sample();
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    ledger.record(cwd, "note.txt", com.agentcode.session.EvidenceKind.WRITE);
    String checked = com.agentcode.session.EvidenceChecker.apply(
        "已写入 note.txt",
        ledger, cwd, com.agentcode.session.CheckContext.dailyWrite());
    assertFalse(checked.contains("未知路径"), checked);
  }

  @Test
  void t25LoopWithoutLedgerKeepsOriginalAnswer() throws Exception {
    Path cwd = sample();
    List<String> finals = new ArrayList<>();
    AgentLoop loop = new AgentLoop(answer("结论：看 src/b/Bar.java\n依据：src/b/Bar.java\n未知：无\n下一步：无"),
        DefaultTools.create(), new ToolContext(cwd, new PermissionManager(cwd)), 4,
        new AgentLoopListener() {
          @Override public void onAssistantMessage(String content) { finals.add(content); }
        }, 200_000);
    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("评估一下")));
    String last = lastAssistant(messages);
    assertFalse(last.contains("未知路径"), last);
    assertTrue(finals.stream().noneMatch(text -> text.contains("未知路径")), finals.toString());
  }

  @Test
  void t28UnknownPathAppearsInFinalAssistantTextAndListener() throws Exception {
    Path cwd = sample();
    Files.createDirectories(cwd.resolve("src/b"));
    Files.writeString(cwd.resolve("src/b/Bar.java"), "class Bar {}\n");
    EvidenceLedger ledger = EvidenceLedger.inMemory(cwd);
    List<String> finals = new ArrayList<>();
    ToolContext context = new ToolContext(cwd, new PermissionManager(cwd)).withEvidenceLedger(ledger);
    AgentLoop loop = new AgentLoop(
        answer("结论：Bar 已完成。\n依据：src/b/Bar.java\n未知：无\n下一步：无"),
        DefaultTools.create(), context, 4,
        new AgentLoopListener() {
          @Override public void onAssistantMessage(String content) { finals.add(content); }
        }, 200_000);
    loop.setEvidenceLedger(ledger);
    List<ChatMessage> messages = loop.runTurn(List.of(new ChatMessage.UserMessage("Bar 做了什么")));
    String last = lastAssistant(messages);
    assertTrue(last.contains("未知路径"), last);
    assertTrue(last.contains("src/b/Bar.java"), last);
    assertTrue(finals.stream().anyMatch(text -> text.contains("未知路径")), finals.toString());
  }

  private static ModelAdapter answer(String text) {
    AtomicInteger calls = new AtomicInteger();
    return new ModelAdapter() {
      @Override public AgentStep next(List<ChatMessage> messages) {
        return new AgentStep.AssistantStep(text, AgentStep.Kind.FINAL, null);
      }
      @Override public AgentStep next(List<ChatMessage> messages, AgentLoopListener listener,
          List<ToolDefinition> visibleTools) {
        calls.incrementAndGet();
        return next(messages);
      }
    };
  }

  private static String lastAssistant(List<ChatMessage> messages) {
    return messages.stream()
        .filter(ChatMessage.AssistantMessage.class::isInstance)
        .map(ChatMessage.AssistantMessage.class::cast)
        .map(ChatMessage.AssistantMessage::content)
        .reduce((first, second) -> second)
        .orElse("");
  }

  private static Path sample() throws Exception {
    Path cwd = Files.createTempDirectory("p9-loop-evidence");
    Path foo = cwd.resolve("src/a/Foo.java");
    Files.createDirectories(foo.getParent());
    Files.writeString(foo, "class Foo {}\n");
    Files.writeString(cwd.resolve("note.txt"), "hello\n");
    return cwd;
  }
}
