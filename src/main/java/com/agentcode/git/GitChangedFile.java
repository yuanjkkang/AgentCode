package com.agentcode.git;

/** 工作区中一个变更文件及其 porcelain 状态。 */
public record GitChangedFile(String path, String status) {
}
