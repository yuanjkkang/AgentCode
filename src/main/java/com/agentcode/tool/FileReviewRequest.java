package com.agentcode.tool;

import java.nio.file.Path;

/** 一次待确认的文件修改。Diff 在确认前只存在于内存和界面。 */
public record FileReviewRequest(Path file, String verb, String diff) {
}
