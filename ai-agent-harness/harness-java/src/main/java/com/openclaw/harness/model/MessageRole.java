package com.openclaw.harness.model;

/**
 * 消息角色（Python 版 harness/message.py 的 MessageRole）。
 *
 * <p>兼容性别名：HUMAN=USER、AI=ASSISTANT，与 Python 版保持一致。</p>
 */
public enum MessageRole {

    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant"),
    TOOL("tool"),
    DEVELOPER("developer"),
    /** 兼容性别名 */
    HUMAN("user"),
    /** 兼容性别名 */
    AI("assistant");

    private final String value;

    MessageRole(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    /** 是否等于给定字符串（忽略兼容性别名）。 */
    public boolean is(String other) {
        return value.equalsIgnoreCase(other);
    }

    public static MessageRole of(String raw) {
        if (raw == null) {
            return ASSISTANT;
        }
        for (MessageRole role : values()) {
            if (role.value.equalsIgnoreCase(raw)) {
                return role;
            }
        }
        return ASSISTANT;
    }
}
