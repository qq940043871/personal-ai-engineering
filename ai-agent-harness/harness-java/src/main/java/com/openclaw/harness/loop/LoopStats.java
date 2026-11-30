package com.openclaw.harness.loop;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Main Loop 执行统计（Python 版 LoopStats）。
 */
public class LoopStats {

    private int turns;
    private long totalTokens;
    private int toolCalls;
    private final long startTime = System.currentTimeMillis();
    private int errorCount;

    /** 已执行时间（秒）。 */
    public double elapsedSeconds() {
        return (System.currentTimeMillis() - startTime) / 1000.0;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("turns", turns);
        result.put("total_tokens", totalTokens);
        result.put("tool_calls", toolCalls);
        result.put("elapsed_seconds", Math.round(elapsedSeconds() * 100.0) / 100.0);
        result.put("error_count", errorCount);
        return result;
    }

    public int getTurns() {
        return turns;
    }

    public void setTurns(int turns) {
        this.turns = turns;
    }

    public long getTotalTokens() {
        return totalTokens;
    }

    public void addTokens(long tokens) {
        this.totalTokens += tokens;
    }

    public int getToolCalls() {
        return toolCalls;
    }

    public void addToolCalls(int calls) {
        this.toolCalls += calls;
    }

    public int getErrorCount() {
        return errorCount;
    }

    public void incrementErrorCount() {
        this.errorCount++;
    }
}
