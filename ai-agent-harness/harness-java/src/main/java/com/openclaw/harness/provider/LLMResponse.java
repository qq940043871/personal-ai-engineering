package com.openclaw.harness.provider;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 统一的 LLM 响应格式（Python 版 harness/provider/base.py 的 LLMResponse）。
 */
public class LLMResponse {

    /** 文本内容 */
    private String content = "";
    /** 工具调用请求（可为空） */
    private final java.util.List<ToolCall> toolCalls = new java.util.ArrayList<>();
    /** Token 消耗 */
    private Usage usage;
    /** 停止原因 */
    private String stopReason = "end_turn";
    /** 原始响应（调试用） */
    private Map<String, Object> raw;

    public LLMResponse() {
    }

    public LLMResponse(String content) {
        this.content = content;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content == null ? "" : content;
    }

    public List<ToolCall> getToolCalls() {
        return Collections.unmodifiableList(toolCalls);
    }

    public void addToolCall(ToolCall call) {
        this.toolCalls.add(call);
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }

    public Usage getUsage() {
        return usage;
    }

    public void setUsage(Usage usage) {
        this.usage = usage;
    }

    public String getStopReason() {
        return stopReason;
    }

    public void setStopReason(String stopReason) {
        this.stopReason = stopReason;
    }

    public Map<String, Object> getRaw() {
        return raw;
    }

    public void setRaw(Map<String, Object> raw) {
        this.raw = raw;
    }
}
