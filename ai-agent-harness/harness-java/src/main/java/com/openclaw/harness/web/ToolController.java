package com.openclaw.harness.web;

import java.util.LinkedHashMap;
import java.util.Map;

import com.openclaw.harness.tools.ToolRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工具 API：列出已注册工具 / 手动调用某个工具（调试用）。
 */
@RestController
@RequestMapping("/api/tools")
public class ToolController {

    private final ToolRegistry tools;

    @Autowired
    public ToolController(ToolRegistry tools) {
        this.tools = tools;
    }

    /** 列出所有工具定义（传给 LLM 的格式）。 */
    @GetMapping
    public Map<String, Object> list() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("tools", tools.getDefinitions());
        response.put("names", tools.listTools());
        response.put("categories", tools.listByCategory());
        return response;
    }

    /** 手动调用工具。 */
    @PostMapping("/{name}")
    public ResponseEntity<Map<String, Object>> invoke(@PathVariable String name,
                                                     @RequestBody Map<String, Object> args) {
        if (tools.get(name) == null) {
            return ResponseEntity.notFound().build();
        }
        try {
            String result = tools.dispatch(name, args);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("result", result);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.ok(response);
        }
    }
}
