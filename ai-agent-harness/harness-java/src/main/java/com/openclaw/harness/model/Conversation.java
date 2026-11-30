package com.openclaw.harness.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 对话上下文（Python 版 harness/message.py 的 Conversation）。
 *
 * <p>管理一组消息与元数据；{@code countTokens()} 缺省按「字符数 / 4」估算。</p>
 */
public class Conversation {

    private String id;
    private final List<Message> messages = new ArrayList<>();
    private final Map<String, Object> metadata = new LinkedHashMap<>();
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    public void add(Message message) {
        messages.add(message);
        updatedAt = Instant.now();
    }

    public Message addUser(String content) {
        Message msg = Message.user(content);
        add(msg);
        return msg;
    }

    public Message addAssistant(String content) {
        Message msg = Message.assistant(content);
        add(msg);
        return msg;
    }

    public Message addTool(String content, String toolCallId, String toolName) {
        Message msg = Message.tool(content, toolCallId, toolName);
        add(msg);
        return msg;
    }

    public List<Message> getRecent(int n) {
        if (n <= 0 || n >= messages.size()) {
            return new ArrayList<>(messages);
        }
        return new ArrayList<>(messages.subList(messages.size() - n, messages.size()));
    }

    /** 缺省估算：字符数 / 4（与 Python 版 count_tokens(counter=None) 一致）。 */
    public int countTokens() {
        int total = 0;
        for (Message msg : messages) {
            total += (msg.getContent() == null ? 0 : msg.getContent().length()) / 4;
        }
        return total;
    }

    public void clear() {
        messages.clear();
        updatedAt = Instant.now();
    }

    public List<Map<String, Object>> toList() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Message msg : messages) {
            result.add(msg.toMap());
        }
        return result;
    }

    public List<Message> getMessages() {
        return new ArrayList<>(messages);
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
