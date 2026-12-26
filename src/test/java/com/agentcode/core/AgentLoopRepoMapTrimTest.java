package com.agentcode.core;

import com.agentcode.context.RepoMapService;
import com.agentcode.instructions.SystemPromptAssembler;
import com.agentcode.model.ModelAdapter;
import com.agentcode.permissions.PermissionDecision;
import com.agentcode.permissions.PermissionManager;
import com.agentcode.permissions.PermissionStore;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tools.DefaultTools;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentLoopRepoMapTrimTest {
  @Test
  void overBudgetTaskTrimNotifiesOnceAndKeepsNamedType() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-trim");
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

    List<String> progress = new ArrayList<>();
    List<String> prompts = new ArrayList<>();
    AgentLoop loop = loop(cwd, messages -> {
      prompts.add(systemText(messages));
      return new AgentStep.AssistantStep("看到了", AgentStep.Kind.FINAL, null);
    }, progress);

    loop.runTurn(List.of(new ChatMessage.UserMessage("请修改 ZzLateType")));

    assertTrue(progress.stream().anyMatch(line -> line.contains("仓库摘要已按当前任务裁剪")), progress.toString());
    assertTrue(prompts.stream().anyMatch(text -> text.contains("ZzLateType")), prompts.toString());
    assertTrue(prompts.stream().anyMatch(text -> text.contains("已按当前任务裁剪")), prompts.toString());
  }

  @Test
  void smallRepoDoesNotNotifyTaskTrim() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-loop-small");
    Files.writeString(cwd.resolve("Greeter.java"), """
        public class Greeter {
          public String greet() { return "hi"; }
        }
        """);
    List<String> progress = new ArrayList<>();
    AgentLoop loop = loop(cwd, messages -> new AgentStep.AssistantStep("好", AgentStep.Kind.FINAL, null), progress);

    loop.runTurn(List.of(new ChatMessage.UserMessage("改 Greeter")));

    assertFalse(progress.stream().anyMatch(line -> line.contains("仓库摘要已按当前任务裁剪")), progress.toString());
  }

  private static AgentLoop loop(Path cwd, ModelAdapter model, List<String> progress) throws Exception {
    PermissionManager permissions = new PermissionManager(
        cwd,
        new PermissionStore(Files.createTempFile("permissions-trim", ".json")),
        request -> PermissionDecision.ALLOW_ONCE);
    RepoMapService maps = new RepoMapService();
    AgentLoop loop = new AgentLoop(model, DefaultTools.create(),
        new ToolContext(cwd, permissions), 4, new AgentLoopListener() {
          @Override
          public void onProgressMessage(String content) {
            progress.add(content);
          }
        }, 200_000);
    loop.setPromptAssembler(new SystemPromptAssembler(maps));
    loop.setRepoMapService(maps);
    return loop;
  }

  private static String systemText(List<ChatMessage> messages) {
    if (messages == null || messages.isEmpty()) return "";
    if (messages.getFirst() instanceof ChatMessage.SystemMessage system) {
      return system.content() == null ? "" : system.content();
    }
    return "";
  }
}
