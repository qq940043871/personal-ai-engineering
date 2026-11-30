package com.openclaw.harness.middleware;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 拦截上下文（Python 版 harness/middleware.py 的 InterceptContext）。
 */
public class InterceptContext {

    public enum Phase {
        PRE_TOOL_CALL, POST_TOOL_CALL, PRE_LLM_CALL, POST_LLM_CALL, PRE_RESPONSE, POST_RESPONSE
    }

    private Phase phase;
    private String timestamp = Instant.now().toString();
    private String sessionId = "";
    private int turnCount;
    private String toolName;
    private Map<String, Object> toolArgs;
    private Object toolResult;
    private Map<String, Object> llmMessages;
    private String llmResponse;
    private String userMessage;
    private final Map<String, Object> metadata = new LinkedHashMap<>();

    public InterceptContext(Phase phase) {
        this.phase = phase;
    }

    public Phase getPhase() {
        return phase;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public int getTurnCount() {
        return turnCount;
    }

    public void setTurnCount(int turnCount) {
        this.turnCount = turnCount;
    }

    public String getToolName() {
        return toolName;
    }

    public void setToolName(String toolName) {
        this.toolName = toolName;
    }

    public Map<String, Object> getToolArgs() {
        return toolArgs;
    }

    public void setToolArgs(Map<String, Object> toolArgs) {
        this.toolArgs = toolArgs;
    }

    public Object getToolResult() {
        return toolResult;
    }

    public void setToolResult(Object toolResult) {
        this.toolResult = toolResult;
    }

    public Map<String, Object> getLlmMessages() {
        return llmMessages;
    }

    public void setLlmMessages(Map<String, Object> llmMessages) {
        this.llmMessages = llmMessages;
    }

    public String getLlmResponse() {
        return llmResponse;
    }

    public void setLlmResponse(String llmResponse) {
        this.llmResponse = llmResponse;
    }

    public String getUserMessage() {
        return userMessage;
    }

    public void setUserMessage(String userMessage) {
        this.userMessage = userMessage;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }
}
