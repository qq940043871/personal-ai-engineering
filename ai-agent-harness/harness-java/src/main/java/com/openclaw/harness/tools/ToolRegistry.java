package com.openclaw.harness.tools;
import com.openclaw.harness.util.Log;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 工具注册表（Python 版 harness/tools/registry.py 的 ToolRegistry）。
 *
 * <p>支持动态注册、按名分发、并发执行（Java 版用线程池替代 asyncio.gather）。</p>
 */
public class ToolRegistry {

    private final Map<String, ToolDefinition> tools = new LinkedHashMap<>();

    // ── 注册 ─────────────────────────────────────────────────

    /** 动态注册。 */
    public void register(ToolDefinition tool) {
        if (tools.containsKey(tool.getName())) {
            Log.warn( "覆盖已存在的工具: {0}", tool.getName());
        }
        tools.put(tool.getName(), tool);
    }

    /** 注册便捷方法（与 Python 版装饰器等价）。 */
    public ToolDefinition register(String name, String description, Map<String, Object> parameters,
                                   ToolHandler handler) {
        return register(name, description, parameters, handler, "general", null);
    }

    public ToolDefinition register(String name, String description, Map<String, Object> parameters,
                                   ToolHandler handler, String category, List<String> examples) {
        ToolDefinition tool = new ToolDefinition(name, description, parameters, handler, category, examples);
        register(tool);
        return tool;
    }

    public boolean unregister(String name) {
        if (tools.remove(name) != null) {
            return true;
        }
        return false;
    }

    // ── 查询 ─────────────────────────────────────────────────

    public ToolDefinition get(String name) {
        return tools.get(name);
    }

    /** 获取工具定义列表（传给 LLM 的格式）。 */
    public List<Map<String, Object>> getDefinitions() {
        return getDefinitions(null);
    }

    public List<Map<String, Object>> getDefinitions(String category) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (ToolDefinition tool : tools.values()) {
            if (category == null || category.equals(tool.getCategory())) {
                result.add(tool.toLlmSchema());
            }
        }
        return result;
    }

    public List<String> listTools() {
        return new ArrayList<>(tools.keySet());
    }

    public Map<String, List<String>> listByCategory() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (ToolDefinition tool : tools.values()) {
            result.computeIfAbsent(tool.getCategory(), k -> new ArrayList<>()).add(tool.getName());
        }
        return result;
    }

    public Collection<ToolDefinition> all() {
        return Collections.unmodifiableCollection(tools.values());
    }

    // ── 分发执行 ─────────────────────────────────────────────

    /**
     * 根据名称分发并执行工具。
     *
     * @return 工具执行结果字符串
     */
    public String dispatch(String name, Map<String, Object> args) {
        ToolDefinition tool = tools.get(name);
        if (tool == null) {
            throw new ToolNotFoundError("工具 '" + name + "' 不存在。可用工具: " + listTools());
        }
        try {
            // 过滤掉不存在的参数（与 Python 版一致）
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>)
                    tool.getParameters().getOrDefault("properties", new LinkedHashMap<String, Object>());
            Map<String, Object> validArgs = new LinkedHashMap<>();
            if (args != null) {
                for (Map.Entry<String, Object> entry : args.entrySet()) {
                    if (properties.containsKey(entry.getKey())) {
                        validArgs.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            return tool.getHandler().handle(validArgs);
        } catch (ToolArgumentError | ToolExecutionError e) {
            throw e;
        } catch (Exception e) {
            throw new ToolExecutionError("工具 '" + name + "' 执行失败: " + e.getMessage(), e);
        }
    }

    /** 安全分发执行（捕获所有异常）。 */
    public ToolResult dispatchSafe(String name, Map<String, Object> args) {
        try {
            return ToolResult.ok(dispatch(name, args));
        } catch (Exception e) {
            return ToolResult.fail(e.getMessage());
        }
    }

    // ── 批量执行 ─────────────────────────────────────────────

    /**
     * 并发执行多个工具调用（替代 Python 版 dispatch_parallel）。
     *
     * @param calls [(toolName, args), ...]
     * @return 与 calls 顺序一致的结果列表
     */
    public List<ToolResult> dispatchParallel(List<Map.Entry<String, Map<String, Object>>> calls) {
        return dispatchParallel(calls, 10);
    }

    public List<ToolResult> dispatchParallel(List<Map.Entry<String, Map<String, Object>>> calls,
                                            int maxConcurrent) {
        List<ToolResult> results = new ArrayList<>(Collections.nCopies(calls.size(), null));
        if (calls.isEmpty()) {
            return results;
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(maxConcurrent, calls.size()));
        try {
            List<Future<ToolResult>> futures = new ArrayList<>();
            for (int i = 0; i < calls.size(); i++) {
                final int index = i;
                Map.Entry<String, Map<String, Object>> call = calls.get(i);
                futures.add(pool.submit(() -> dispatchSafe(call.getKey(), call.getValue())));
            }
            for (int i = 0; i < futures.size(); i++) {
                try {
                    results.set(i, futures.get(i).get());
                } catch (Exception e) {
                    results.set(i, ToolResult.fail(e.getMessage()));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return results;
    }

    // ── 工具组 ───────────────────────────────────────────────

    /** 工具组——一组相关工具的组合（Python 版 ToolGroup）。 */
    public static class ToolGroup {
        private final ToolRegistry registry;
        private final String name;
        private final List<String> toolNames;

        public ToolGroup(ToolRegistry registry, String name, List<String> toolNames) {
            this.registry = registry;
            this.name = name;
            this.toolNames = toolNames;
        }

        public List<Map<String, Object>> getDefinitions() {
            List<Map<String, Object>> result = new ArrayList<>();
            for (String toolName : toolNames) {
                ToolDefinition tool = registry.get(toolName);
                if (tool != null) {
                    result.add(tool.toLlmSchema());
                }
            }
            return result;
        }

        public String dispatch(String toolName, Map<String, Object> args) {
            if (!toolNames.contains(toolName)) {
                throw new ToolNotFoundError("工具 '" + toolName + "' 不在组 '" + name + "' 中");
            }
            return registry.dispatch(toolName, args);
        }
    }

    public ToolGroup createGroup(String name, List<String> toolNames) {
        return new ToolGroup(this, name, toolNames);
    }
}
