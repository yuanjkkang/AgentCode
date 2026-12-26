/**
 * 权限、Git 和工作区解析共用的文件系统原语。
 *
 * <p>路径比较必须走 {@link com.agentcode.fs.CanonicalPath}。
 * 只做绝对路径规范化不够，因为 macOS 上 {@code /var} 与 {@code /private/var}
 * 指向同一目录。
 *
 * <p>{@link com.agentcode.fs.PathRuleService} 负责忽略规则和敏感文件判定。
 * 界面只提供 {@link com.agentcode.fs.SecretReadPrompt}，不解析忽略文件。
 */
package com.agentcode.fs;
