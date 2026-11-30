package com.openclaw.harness.tools;

import java.util.Map;

/**
 * 工具执行器（Python 版 handler 的 Java 对应物）。
 *
 * <p>入参为过滤后的工具参数 map；返回字符串结果。抛出的异常由注册表包装为
 * {@link ToolExecutionError}。</p>
 */
@FunctionalInterface
public interface ToolHandler {

    String handle(Map<String, Object> args) throws Exception;
}
