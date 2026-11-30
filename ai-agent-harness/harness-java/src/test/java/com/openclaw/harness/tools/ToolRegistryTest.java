package com.openclaw.harness.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** ToolRegistry 注册 / 分发 / 并发执行测试。 */
class ToolRegistryTest {

    private ToolRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new ToolRegistry();
        registry.register("echo", "回显参数",
                new HashMap<String, Object>() {{
                    put("type", "object");
                    put("properties", new HashMap<String, Object>() {{ put("text", new HashMap<String, Object>() {{ put("type", "string"); }}); }});
                }},
                args -> String.valueOf(args.get("text")));
        registry.register("boom", "总是失败",
                new HashMap<String, Object>(),
                args -> { throw new IllegalStateException("boom"); });
    }

    @Test
    void definitionsExposeLlmSchema() {
        assertEquals(2, registry.getDefinitions().size());
        assertEquals("echo", registry.getDefinitions().get(0).get("name"));
    }

    @Test
    void dispatchPassesFilteredArgs() {
        Map<String, Object> args = new HashMap<>();
        args.put("text", "hello");
        args.put("unknown", "ignored");
        assertEquals("hello", registry.dispatch("echo", args));
    }

    @Test
    void dispatchMissingToolFails() {
        assertThrows(ToolNotFoundError.class, () -> registry.dispatch("nope", new HashMap<String, Object>()));
    }

    @Test
    void dispatchSafeWrapsErrors() {
        ToolResult result = registry.dispatchSafe("boom", new HashMap<String, Object>());
        assertTrue(!result.isSuccess());
        assertTrue(result.getContent().contains("boom"));
    }

    @Test
    void parallelDispatchPreservesOrder() {
        Map<String, Object> a = new HashMap<>();
        a.put("text", "a");
        Map<String, Object> b = new HashMap<>();
        b.put("text", "b");
        java.util.List<Map.Entry<String, Map<String, Object>>> calls = new java.util.ArrayList<>();
        calls.add(new java.util.AbstractMap.SimpleEntry<>("echo", a));
        calls.add(new java.util.AbstractMap.SimpleEntry<>("boom", b));
        calls.add(new java.util.AbstractMap.SimpleEntry<>("echo", a));

        java.util.List<ToolResult> results = registry.dispatchParallel(calls);
        assertEquals(3, results.size());
        assertTrue(results.get(0).isSuccess());
        assertTrue(!results.get(1).isSuccess());
        assertTrue(results.get(2).isSuccess());
    }
}
