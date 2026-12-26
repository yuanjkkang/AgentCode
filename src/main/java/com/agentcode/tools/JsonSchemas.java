package com.agentcode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

final class JsonSchemas {
  static final ObjectMapper MAPPER = new ObjectMapper();

  private JsonSchemas() {
  }

  /** 返回空的 {"type": "object"}，留给没有真实参数的 PlaceholderTool。 */
  static JsonNode emptySchema() {
    return MAPPER.createObjectNode().put("type", "object");
  }

  /** 开始构建 {"type":"object"} 的 JSON Schema。 */
  static ObjectNode schema() {
    return MAPPER.createObjectNode().put("type", "object");
  }

  /** 创建字符串属性节点：{"type":"string","description":…}。 */
  static ObjectNode stringProp(String description) {
    return MAPPER.createObjectNode().put("type", "string").put("description", description);
  }

  /** 创建整数属性节点：{"type":"integer","description":…}。 */
  static ObjectNode integerProp(String description) {
    return MAPPER.createObjectNode().put("type", "integer").put("description", description);
  }

  /** 创建布尔属性节点：{"type":"boolean","description":…}。 */
  static ObjectNode booleanProp(String description) {
    return MAPPER.createObjectNode().put("type", "boolean").put("description", description);
  }

  /** 创建数组属性节点：{"type":"array","items":{"type":…},"description":…}。 */
  static ObjectNode arrayProp(String itemsType, String description) {
    return MAPPER.createObjectNode()
        .put("type", "array")
        .<ObjectNode>set("items", MAPPER.createObjectNode().put("type", itemsType))
        .put("description", description);
  }

  /** 标记必填字段。 */
  static ObjectNode required(ObjectNode schema, String... fields) {
    ArrayNode arr = schema.putArray("required");
    for (String f : fields) arr.add(f);
    return schema;
  }

  static String text(JsonNode input, String field, String fallback) {
    JsonNode value = input == null ? null : input.get(field);
    return value == null || value.isNull() ? fallback : value.asText(fallback);
  }

  static String textAny(JsonNode input, String fallback, String... fields) {
    if (input == null || fields == null) return fallback;
    for (String field : fields) {
      JsonNode value = input.get(field);
      if (value != null && !value.isNull()) return value.asText(fallback);
    }
    return fallback;
  }

  static boolean has(JsonNode input, String field) {
    if (input == null || field == null) return false;
    JsonNode value = input.get(field);
    return value != null && !value.isNull();
  }

  static int integer(JsonNode input, String field, int fallback) {
    if (!has(input, field)) return fallback;
    return input.get(field).asInt(fallback);
  }

  static int integerAny(JsonNode input, int fallback, String... fields) {
    if (input == null || fields == null) return fallback;
    for (String field : fields) {
      if (has(input, field)) return input.get(field).asInt(fallback);
    }
    return fallback;
  }

  static boolean bool(JsonNode input, String field, boolean fallback) {
    if (!has(input, field)) return fallback;
    return input.get(field).asBoolean(fallback);
  }
}
