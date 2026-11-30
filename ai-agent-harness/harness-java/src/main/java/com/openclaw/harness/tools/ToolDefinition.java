package com.openclaw.harness.tools;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具定义（Python 版 harness/tools/base.py 的 ToolDefinition）。
 *
 * <p>name 唯一标识；description 供 LLM 决策；parameters 为 JSON Schema；
 * handler 为实际执行逻辑（Java 版用 {@link ToolHandler} 函数式接口替代 Python 的同步/异步函数）。</p>
 */
public class ToolDefinition {

    private final String name;
    private final String description;
    private final Map<String, Object> parameters;
    private final ToolHandler handler;
    private final String category;
    private final List<String> examples;

    public ToolDefinition(String name, String description, Map<String, Object> parameters,
                         ToolHandler handler, String category, List<String> examples) {
        this.name = name;
        this.description = description == null ? "" : description;
        this.parameters = parameters == null
                ? new LinkedHashMap<String, Object>() {{ put("type", "object"); put("properties", new LinkedHashMap<String, Object>()); }}
                : new LinkedHashMap<>(parameters);
        this.handler = handler;
        this.category = category == null ? "general" : category;
        this.examples = examples == null ? Collections.emptyList() : Collections.unmodifiableList(examples);
    }

    /** 转换为 LLM 可理解的工具描述格式。 */
    public Map<String, Object> toLlmSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("name", name);
        schema.put("description", description);
        schema.put("parameters", parameters);
        if (!examples.isEmpty()) {
            schema.put("examples", examples);
        }
        return schema;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public Map<String, Object> getParameters() {
        return Collections.unmodifiableMap(parameters);
    }

    public ToolHandler getHandler() {
        return handler;
    }

    public String getCategory() {
        return category;
    }

    public List<String> getExamples() {
        return examples;
    }
}
