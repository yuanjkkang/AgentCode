package com.agentcode.tools;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestCommandDetectorTest {
  @Test
  void mavenQuietTestIsRecognized() {
    assertTrue(TestCommandDetector.detect("mvn", List.of("-q", "test")));
    assertTrue(TestCommandDetector.detect("mvn -q test", List.of()));
  }

  @Test
  void echoMvnTestIsNotATestCommand() {
    assertFalse(TestCommandDetector.detect("echo mvn test", List.of()));
    assertFalse(TestCommandDetector.detect("echo", List.of("mvn", "test")));
  }

  @Test
  void listedRunnersWithTestArgumentAreRecognized() {
    assertTrue(TestCommandDetector.detect("./mvnw", List.of("verify")));
    assertTrue(TestCommandDetector.detect("/usr/bin/gradle", List.of("test")));
    assertTrue(TestCommandDetector.detect("npm", List.of("test")));
    assertTrue(TestCommandDetector.detect("pnpm", List.of("test")));
    assertTrue(TestCommandDetector.detect("yarn", List.of("test")));
    assertTrue(TestCommandDetector.detect("go", List.of("test", "./...")));
    assertTrue(TestCommandDetector.detect("cargo", List.of("test")));
    assertTrue(TestCommandDetector.detect("pytest", List.of("-q")));
    assertTrue(TestCommandDetector.detect("python3", List.of("-m", "pytest")));
    assertTrue(TestCommandDetector.detect("python", List.of("-m", "pytest", "-q")));
  }

  @Test
  void ordinaryCommandsAreNotTests() {
    assertFalse(TestCommandDetector.detect("mvn", List.of("-q", "package")));
    assertFalse(TestCommandDetector.detect("npm", List.of("install")));
    assertFalse(TestCommandDetector.detect("python3", List.of("script.py")));
    assertFalse(TestCommandDetector.detect("ls", List.of()));
  }
}
