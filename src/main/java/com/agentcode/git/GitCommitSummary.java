package com.agentcode.git;

/** 最近提交的短摘要，只包含短 hash、作者、时间和标题。 */
public record GitCommitSummary(String shortHash, String author, String time, String title) {
}
