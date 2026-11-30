package com.openclaw.harness.middleware;

import java.util.ArrayList;
import java.util.List;

/**
 * 中间件链（按注册顺序执行；任一 middleware 返回 allowed=false 即短路）。
 */
public class MiddlewareChain {

    private final List<Middleware> middlewares = new ArrayList<>();

    public MiddlewareChain add(Middleware middleware) {
        middlewares.add(middleware);
        return this;
    }

    public List<Middleware> all() {
        return new ArrayList<>(middlewares);
    }

    /**
     * 依次执行所有中间件。
     *
     * @return 最终拦截结果（全部通过时为 allowed=true）
     */
    public InterceptResult apply(InterceptContext context) {
        InterceptResult current = new InterceptResult();
        for (Middleware middleware : middlewares) {
            current = middleware.intercept(context);
            if (!current.isAllowed()) {
                return current;
            }
        }
        return current;
    }

    public boolean isEmpty() {
        return middlewares.isEmpty();
    }
}
