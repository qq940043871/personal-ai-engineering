package com.openclaw.harness.web;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 健康检查 / 运行指标。
 */
@RestController
public class HealthController {

    private final com.openclaw.harness.cost.CostTracker costTracker;

    public HealthController(com.openclaw.harness.cost.CostTracker costTracker) {
        this.costTracker = costTracker;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", "ok");
        response.put("service", "openclaw-harness-java");
        return response;
    }

    @GetMapping("/api/metrics")
    public Map<String, Object> metrics() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("cost", costTracker.report());
        return response;
    }
}
