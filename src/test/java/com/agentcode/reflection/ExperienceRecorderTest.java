package com.agentcode.reflection;

import com.agentcode.instructions.SystemPromptAssembler;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ExperienceRecorderTest {
  @TempDir Path tempDir;

  @Test
  void emptyColumnsWriteNoneAndUncitedInjectionIsMarked() {
    ExperienceRecorder recorder = new ExperienceRecorder("s1", new ExperienceChainStore(tempDir));
    recorder.beginTurn();
    recorder.recordInjected(List.of(new SystemPromptAssembler.InjectedBullet("tip-1", "先读文件")));
    recorder.completeTurn(ReflectionService.ReflectionTurnResult.none());

    String view = recorder.view(false);
    assertTrue(view.contains("[bullet:tip-1]"), view);
    assertTrue(view.contains("未引用"), view);
    assertTrue(view.contains("本轮未改计数"), view);
  }

  @Test
  void citationOfUninjectedBulletIsMarked() {
    ExperienceRecorder recorder = new ExperienceRecorder("s1", new ExperienceChainStore(tempDir));
    recorder.beginTurn();
    recorder.recordAssistantText("我会按 [bullet:missing] 继续");
    recorder.completeTurn(ReflectionService.ReflectionTurnResult.none());

    String view = recorder.view(false);
    assertTrue(view.contains("引用了未注入条目"), view);
  }

  @Test
  void inProgressViewShowsPreviousCompletedTurn() {
    ExperienceRecorder recorder = new ExperienceRecorder("s1", new ExperienceChainStore(tempDir));
    recorder.beginTurn();
    recorder.recordInjected(List.of(new SystemPromptAssembler.InjectedBullet("tip-1", "先读文件")));
    recorder.completeTurn(ReflectionService.ReflectionTurnResult.none());
    recorder.beginTurn();

    String view = recorder.view(true);
    assertTrue(view.contains("本轮尚未结束"), view);
    assertTrue(view.contains("[bullet:tip-1]"), view);
  }

  @Test
  void missingChainAsksUserToFinishATurn() {
    ExperienceRecorder recorder = new ExperienceRecorder("s1", new ExperienceChainStore(tempDir));
    assertTrue(recorder.view(false).contains("先完成一轮任务"));
  }
}
