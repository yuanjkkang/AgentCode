package com.agentcode.context;

/**
 * 一次符号查询命中。
 *
 * @param name 符号名或实现类型名
 * @param path 相对路径
 * @param line 行号
 * @param summary 该行摘要
 * @param kind 定义种类；引用可为空
 */
public record SymbolQueryHit(
    String name,
    String path,
    int line,
    String summary,
    SymbolKind kind
) {
}
