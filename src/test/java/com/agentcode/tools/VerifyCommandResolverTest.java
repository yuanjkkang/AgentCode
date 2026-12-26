package com.agentcode.tools;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VerifyCommandResolverTest {
  @Test
  void mavenOnlyDirectoryResolvesToMavenTest() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-verify-maven");
    Files.writeString(cwd.resolve("pom.xml"), "<project></project>");

    VerifyResolveResult result = VerifyCommandResolver.resolve(cwd);

    assertEquals(VerifyResolveStatus.UNIQUE, result.status());
    assertTrue(result.command().command().contains("mvn"), result.command().command());
    assertTrue(result.command().command().contains("test"), result.command().command());
  }

  @Test
  void mavenAndNodeTestScriptAreAmbiguous() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-verify-ambiguous");
    Files.writeString(cwd.resolve("pom.xml"), "<project></project>");
    Files.writeString(cwd.resolve("package.json"), """
        {"scripts":{"test":"jest"}}
        """);

    VerifyResolveResult result = VerifyCommandResolver.resolve(cwd);

    assertEquals(VerifyResolveStatus.AMBIGUOUS, result.status());
  }

  @Test
  void packageJsonWithoutTestScriptIsNotNodeFamily() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-verify-no-script");
    Files.writeString(cwd.resolve("package.json"), """
        {"name":"demo"}
        """);

    VerifyResolveResult result = VerifyCommandResolver.resolve(cwd);

    assertEquals(VerifyResolveStatus.NONE, result.status());
  }

  @Test
  void wrapperScriptIsPreferredWhenPresent() throws Exception {
    Path cwd = Files.createTempDirectory("agentcode-verify-wrapper");
    Files.writeString(cwd.resolve("pom.xml"), "<project></project>");
    Files.writeString(cwd.resolve("mvnw"), "#!/bin/sh\n");

    VerifyResolveResult result = VerifyCommandResolver.resolve(cwd);

    assertEquals(VerifyResolveStatus.UNIQUE, result.status());
    assertTrue(result.command().command().contains("mvnw"), result.command().command());
  }
}
