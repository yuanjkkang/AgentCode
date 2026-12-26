package com.agentcode.git;

import java.util.List;

/** 只读 Git 状态：当前分支、是否 detached，以及变更文件列表。 */
public record GitStatusSnapshot(String branch, boolean detached, List<GitChangedFile> files) {
}
