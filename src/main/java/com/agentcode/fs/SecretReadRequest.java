package com.agentcode.fs;

/** 敏感配置文件本次读取确认。{@code path} 只含相对路径，不含文件内容。 */
public record SecretReadRequest(String path) {
}
