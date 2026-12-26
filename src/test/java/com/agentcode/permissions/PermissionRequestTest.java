package com.agentcode.permissions;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PermissionRequestTest {
  @Test
  void canonicalConstructorKeepsEditKind() {
    PermissionRequest request = new PermissionRequest(
        PermissionKind.EDIT, "Allow edit", "notes.md", List.of(PermissionDecision.ALLOW_ONCE));

    assertEquals(PermissionKind.EDIT, request.kind());
  }

  @Test
  void legacyConstructorParsesEditWireName() {
    PermissionRequest request = new PermissionRequest(
        "edit", "Allow edit", "notes.md", List.of(PermissionDecision.ALLOW_ONCE));

    assertEquals(PermissionKind.EDIT, request.kind());
    assertEquals("edit", request.kind().wireName());
  }

  @Test
  void legacyConstructorParsesCommandWireName() {
    PermissionRequest request = new PermissionRequest(
        "command", "Allow command", "git status", List.of(PermissionDecision.ALLOW_ONCE));

    assertEquals(PermissionKind.COMMAND, request.kind());
    assertEquals("command", request.kind().wireName());
  }

  @Test
  void legacyConstructorRejectsUnknownKind() {
    assertThrows(IllegalArgumentException.class, () -> new PermissionRequest(
        "unknown", "Allow edit", "notes.md", List.of(PermissionDecision.ALLOW_ONCE)));
  }

  @Test
  void canonicalConstructorRejectsNullKind() {
    assertThrows(IllegalArgumentException.class, () -> new PermissionRequest(
        (PermissionKind) null, "Allow edit", "notes.md", List.of(PermissionDecision.ALLOW_ONCE)));
  }
}
