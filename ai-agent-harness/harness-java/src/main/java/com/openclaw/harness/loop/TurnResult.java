package com.openclaw.harness.loop;

import com.openclaw.harness.provider.LLMResponse;

import java.util.List;
import java.util.Map;

/**
 * 单轮执行结果（Python 版 TurnResult）。
 */
public class TurnResult {

    private final int turn;
    private final LLMResponse response;
    private final List<Map<String, Object>> toolResults;
    private final double elapsed;

    public TurnResult(int turn, LLMResponse response, List<Map<String, Object>> toolResults, double elapsed) {
        this.turn = turn;
        this.response = response;
        this.toolResults = toolResults;
        this.elapsed = elapsed;
    }

    public int getTurn() {
        return turn;
    }

    public LLMResponse getResponse() {
        return response;
    }

    public List<Map<String, Object>> getToolResults() {
        return toolResults;
    }

    public double getElapsed() {
        return elapsed;
    }
}
