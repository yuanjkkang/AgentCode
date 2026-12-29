package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.agentcode.subagent.SubagentRunner;
import com.agentcode.tool.ToolContext;
import com.agentcode.tool.ToolDefinition;
import com.agentcode.tool.ToolResult;

/**
 * 主会话发起的只读探索。真正的子循环由 {@link SubagentRunner} 执行。
 *
 * <p>主会话只收回摘要和引用路径。探索失败时返回原因，本轮继续。
 */
public final class ExploreTool implements ToolDefinition {
  @Override
  public boolean canRunInParallel(com.fasterxml.jackson.databind.JsonNode input, ToolContext context) {
    return true;
  }

  private final SubagentRunner runner;

  public ExploreTool(SubagentRunner runner) {
    this.runner = runner;
  }

  /** 子循环步数上限与主循环保持一致。 */
  public void setMaxSteps(int maxSteps) {
    if (runner != null) runner.setMaxSteps(maxSteps);
  }

  /** 生产循环创建后，把主循环步数上限交给探索工具。 */
  public static void bindMaxSteps(com.agentcode.tool.ToolRegistry tools, int maxSteps) {
    if (tools == null) return;
    var tool = tools.find("explore");
    if (tool instanceof ExploreTool explore) explore.setMaxSteps(maxSteps);
  }

  public void setModel(com.agentcode.model.ModelAdapter model) {
    if (runner != null) runner.setModel(model);
  }

  /** 界面切换模型后，把新适配器交给已注册的探索工具。 */
  public static void bindModel(com.agentcode.tool.ToolRegistry tools, com.agentcode.model.ModelAdapter model) {
    if (tools == null) return;
    var tool = tools.find("explore");
    if (tool instanceof ExploreTool explore) explore.setModel(model);
  }

  @Override public String name() { return "explore"; }

  @Override public String description() {
    return "Run a read-only exploration in an independent context and return a summary with cited paths. "
        + "Issue several independent explore calls in the same response to run up to 3 in parallel.";
  }

  @Override public JsonNode inputSchema() {
    ObjectNode schema = JsonSchemas.schema();
    ObjectNode props = schema.putObject("properties");
    props.set("goal", JsonSchemas.stringProp("Exploration goal"));
    props.set("scope", JsonSchemas.stringProp("Optional scope, such as a directory or topic"));
    return JsonSchemas.required(schema, "goal");
  }

  @Override
  public ToolResult run(JsonNode input, ToolContext context) {
    if (runner == null) return ToolResult.error("探索失败：未注入探索运行器");
    String goal = JsonSchemas.text(input, "goal", "");
    if (goal.isBlank()) return ToolResult.error("goal is required");
    String scope = JsonSchemas.text(input, "scope", "");
    int steps = context == null ? 0 : context.maxSteps();
    String output = runner.run(goal, scope, context, context == null ? null : context.hookService(), steps);
    if (output != null && output.startsWith("探索失败")) return ToolResult.error(output);
    return ToolResult.ok(output);
  }
}
