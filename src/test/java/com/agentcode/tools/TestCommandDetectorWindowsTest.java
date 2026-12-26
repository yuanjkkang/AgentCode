package com.agentcode.tools;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestCommandDetectorWindowsTest {
  @Test
  void windowsWrapperScriptsAreRecognizedAsTests() {
    assertTrue(TestCommandDetector.detect("mvnw.cmd", List.of("test")));
    assertTrue(TestCommandDetector.detect("gradlew.bat", List.of("test")));
    assertTrue(TestCommandDetector.detect("mvnw.cmd test", List.of()));
  }

  @Test
  void echoStillIsNotATestCommand() {
    assertFalse(TestCommandDetector.detect("echo mvnw.cmd test", List.of()));
  }
}
