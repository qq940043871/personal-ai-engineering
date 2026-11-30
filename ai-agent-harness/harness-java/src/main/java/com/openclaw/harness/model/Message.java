package com.openclaw.harness.model;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 通用消息结构（Python 版 harness/message.py 的 Message）。
 *
 * <p>用于表示 Agent 对话中的单条消息；{@link #toMap()} 产出 OpenAI 格式的消息字典，
 * 与 Python 版 {@code to_dict()} 一致。</p>
 */
public class Message {

    private MessageRole role;
    private String content;
    private String name;
    private String toolCallId;
    private String toolName;
    private Map<String, Object> metadata = new LinkedHashMap<>();
    private Instant timestamp = Instant.now();

    public Message() {
    }

    public Message(MessageRole role, String content) {
        this.role = role;
        this.content = content;
    }

    // ── 静态工厂 ─────────────────────────────────────────────

    public static Message user(String content) {
        return new Message(MessageRole.USER, content);
    }

    public static Message assistant(String content) {
        return new Message(MessageRole.ASSISTANT, content);
    }

    public static Message system(String content) {
        return new Message(MessageRole.SYSTEM, content);
    }

    public static Message tool(String content, String toolCallId, String toolName) {
        Message msg = new Message(MessageRole.TOOL, content);
        msg.toolCallId = toolCallId;
        msg.toolName = toolName;
        return msg;
    }

    /** 从 OpenAI 风格字典恢复（role/content/tool_call_id/name）。 */
    public static Message fromMap(Map<String, Object> data) {
        Message msg = new Message();
        msg.role = MessageRole.of(asString(data.get("role")));
        msg.content = asString(data.get("content"));
        msg.name = asString(data.get("name"));
        msg.toolCallId = asString(data.get("tool_call_id"));
        msg.toolName = asString(data.get("tool_name"));
        Object meta = data.get("metadata");
        if (meta instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) meta;
            msg.metadata = new LinkedHashMap<>(m);
        }
        return msg;
    }

    // ── 序列化 ───────────────────────────────────────────────

    /** OpenAI API 格式的消息字典。 */
    public Map<String, Object> toMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("role", role.value());
        result.put("content", content);
        if (name != null && !name.isEmpty()) {
            result.put("name", name);
        }
        if (toolCallId != null && !toolCallId.isEmpty()) {
            result.put("tool_call_id", toolCallId);
        }
        if (toolName != null && !toolName.isEmpty()) {
            result.put("name", toolName);
        }
        return result;
    }

    public Map<String, Object> toAnthropicMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("role", role.value());
        result.put("content", content);
        if (name != null && !name.isEmpty()) {
            result.put("author", name);
        }
        return result;
    }

    /** 简易预览：[ROLE] 前 50 字符… */
    public String preview() {
        String preview = content == null ? "" : content.substring(0, Math.min(50, content.length()));
        String full = content == null ? "" : content;
        if (full.length() > 50) {
            preview += "...";
        }
        return "[" + role.name() + "] " + preview;
    }

    @Override
    public String toString() {
        return preview();
    }

    private static String asString(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    // ── getter / setter ───────────────────────────────────────

    public MessageRole getRole() {
        return role;
    }

    public void setRole(MessageRole role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Map<String, Object> getMetadata() {
        return Collections.unmodifiableMap(metadata);
    }

    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata == null ? new LinkedHashMap<>() : new LinkedHashMap<>(metadata);
    }
}
