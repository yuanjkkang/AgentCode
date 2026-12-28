/**
 * 会话持久化、会话工作区绑定和阅读证据。
 *
 * <p>会话文件格式留在 {@link com.agentcode.session.SessionStore}。
 * 会话绑定的 worktree 由 {@link com.agentcode.session.SessionWorkspace} 解析，三端共用。
 * 阅读证据由 {@link com.agentcode.session.EvidenceLedger} 按会话保存，结论核对由
 * {@link com.agentcode.session.EvidenceChecker} 完成。
 */
package com.agentcode.session;
