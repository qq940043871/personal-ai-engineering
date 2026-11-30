package com.openclaw.harness.provider;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工具调用请求（Python 版 harness/provider/base.py 的 ToolCall）。
 */
public class ToolCall {

    private String id;
    private String name;
    private Map<String, Object> args = new LinkedHashMap<>();

    public ToolCall() {
    }

    public ToolCall(String id, String name, Map<String, Object> args) {
        this.id = id;
        this.name = name;
        this.args = args == null ? new java.util.LinkedHashMap<>() : args;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Map<String, Object> getArgs() {
        return args;
    }

    public void setArgs(Map<String, Object> args) {
        this.args = args == null ? new java.util.LinkedHashMap<>() : args;
    }

    @Override
    public String toString() {
        return name + "(" + args + ")";
    }
}
