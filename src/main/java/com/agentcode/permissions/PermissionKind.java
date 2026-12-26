package com.agentcode.permissions;

/**
 * 权限请求的封闭种类。协议字符串停在 Adapter 边界。
 */
public enum PermissionKind {
  EDIT("edit"),
  COMMAND("command");

  private final String wireName;

  PermissionKind(String wireName) {
    this.wireName = wireName;
  }

  /** Web JSON 等对外协议使用的小写短名。 */
  public String wireName() {
    return wireName;
  }

  /**
   * 解析协议字符串。去掉首尾空白后精确匹配，大小写不折叠。
   * {@code null}、空白或无法识别时返回 {@code null}。
   */
  public static PermissionKind fromWireName(String raw) {
    if (raw == null) return null;
    String name = raw.trim();
    if (name.isEmpty()) return null;
    for (PermissionKind kind : values()) {
      if (kind.wireName.equals(name)) return kind;
    }
    return null;
  }
}
