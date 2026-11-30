package com.openclaw.harness.middleware;

/**
 * 中间件接口（Python 版 harness/middleware.py 的 Middleware）。
 *
 * <p>在工具调用 / LLM 调用的前后插入拦截逻辑（审查、审批、改写等）。</p>
 */
public interface Middleware {

    /**
     * 拦截处理。
     *
     * @return 拦截结果（allowed=false 时主循环终止该操作）
     */
    InterceptResult intercept(InterceptContext context);
}
