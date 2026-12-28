package com.agentcode.context;

/**
 * 一条符号定义。
 *
 * @param name 符号名
 * @param kind 类型或方法
 * @param path 相对工作区的路径
 * @param line 1 起始行号
 * @param owner 所属类型；类型自身为空
 * @param language 语言标记，例如 java、py
 */
public record SymbolRecord(
    String name,
    SymbolKind kind,
    String path,
    int line,
    String owner,
    String language
) {
}
