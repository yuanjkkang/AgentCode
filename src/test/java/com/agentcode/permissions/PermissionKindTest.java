package com.agentcode.permissions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PermissionKindTest {
  @Test
  void parsesEditAndCommandWireNames() {
    assertEquals(PermissionKind.EDIT, PermissionKind.fromWireName("edit"));
    assertEquals(PermissionKind.COMMAND, PermissionKind.fromWireName("command"));
    assertEquals("edit", PermissionKind.EDIT.wireName());
    assertEquals("command", PermissionKind.COMMAND.wireName());
  }

  @Test
  void rejectsUnknownOrBlankWireNames() {
    assertNull(PermissionKind.fromWireName(null));
    assertNull(PermissionKind.fromWireName(""));
    assertNull(PermissionKind.fromWireName("   "));
    assertNull(PermissionKind.fromWireName("EDIT"));
    assertNull(PermissionKind.fromWireName("unknown"));
  }

  @Test
  void trimsWireNameBeforeExactMatch() {
    assertEquals(PermissionKind.EDIT, PermissionKind.fromWireName("  edit  "));
  }
}
