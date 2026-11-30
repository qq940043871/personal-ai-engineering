package com.openclaw.harness.tools;

/** 工具执行失败。 */
public class ToolExecutionError extends RuntimeException {
    public ToolExecutionError(String message) {
        super(message);
    }

    public ToolExecutionError(String message, Throwable cause) {
        super(message, cause);
    }
}
