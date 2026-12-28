package com.agentcode.session;

/**
 * 一条阅读证据。
 *
 * @param path 相对工作区路径
 * @param kind 证据种类
 * @param fingerprint 记录时的文件 SHA-256
 */
public record EvidenceRecord(String path, EvidenceKind kind, String fingerprint) {
}
