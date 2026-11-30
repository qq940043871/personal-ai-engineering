package com.openclaw.harness.tools;

/** 工具不存在。 */
public class ToolNotFoundError extends RuntimeException {
    public ToolNotFoundError(String message) {
        super(message);
    }
}
