/**
 * 工具契约：定义、注册表、上下文和结果。
 *
 * <p>Agent 循环和各端都依赖本包的稳定接口。
 * 具体工具实现放在 {@code com.agentcode.tools}。
 * 测试结果记录也放在本包，因为循环监听器要读取它，而 {@code core} 不能依赖 {@code tools}。
 */
package com.agentcode.tool;
