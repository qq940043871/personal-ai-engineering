package com.openclaw.harness.tools;

/** 工具参数错误。 */
public class ToolArgumentError extends RuntimeException {
    public ToolArgumentError(String message) {
        super(message);
    }
}
