package com.openclaw.harness.tools;

/**
 * 工具执行结果（Python 版 harness/tools/base.py 的 ToolResult）。
 */
public class ToolResult {

    private final boolean success;
    private final String content;
    private final String error;

    private ToolResult(boolean success, String content, String error) {
        this.success = success;
        this.content = content;
        this.error = error;
    }

    public static ToolResult ok(String content) {
        return new ToolResult(true, content, null);
    }

    public static ToolResult fail(String error) {
        return new ToolResult(false, "错误: " + error, error);
    }

    public boolean isSuccess() {
        return success;
    }

    public String getContent() {
        return content;
    }

    public String getError() {
        return error;
    }
}
