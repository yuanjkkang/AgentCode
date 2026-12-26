package com.agentcode.fs;

/**
 * 对未发现认证字段的 {@code .npmrc}、{@code .pypirc}、{@code .netrc} 询问本次是否允许读取。
 *
 * <p>无交互、取消或拒绝都必须失败关闭，不返回文件内容。
 */
public interface SecretReadPrompt {
  SecretReadDecision confirm(SecretReadRequest request);
}
