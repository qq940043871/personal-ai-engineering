package com.openclaw.harness.loop;
import com.openclaw.harness.util.Log;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import com.openclaw.harness.compactor.ContextCompactor;
import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.provider.LLMResponse;
import com.openclaw.harness.provider.ToolCall;
import com.openclaw.harness.session.SessionManager;
import com.openclaw.harness.tools.ToolRegistry;

/**
 * OpenClaw Agent Main Loop（Python 版 harness/main_loop.py）。
 *
 * <p>驱动 Agent 的 Think → Act → Observe 循环。Java 版为同步实现：
 * Python 的 asyncio.gather 并发改用线程池。</p>
 *
 * <p>长任务稳定性三件套（对标 WorkBuddy）：</p>
 * <ul>
 *   <li>上下文自动压缩：{@link #withCompaction} 接入后，每轮 Think 前按用量比阶梯降级</li>
 *   <li>循环内检查点：{@link #withCheckpoint} 接入后，每轮结束把 messages 落盘，崩溃可续跑</li>
 *   <li>token 级流式：Provider 支持时走 completeStream，边收边发 token_delta 事件</li>
 * </ul>
 */
public class MainLoop {

    protected final BaseProvider provider;
    protected final ToolRegistry tools;
    protected final String systemPrompt;
    protected final int maxTurns;
    protected final int maxTokensPerTurn;
    protected final Long tokenBudget;
    protected final Consumer<TurnResult> onTurnComplete;
    protected final Consumer<LoopResult> onLoopComplete;
    protected final com.openclaw.harness.cost.CostTracker costTracker;
    protected final com.openclaw.harness.tracer.Tracer tracer;

    /** 上下文压缩器（null = 不启用自动压缩）。装配期可经 {@link #withCompaction} 注入。 */
    protected ContextCompactor contextCompactor;
    /** 循环内检查点会话（null = 不启用检查点）。装配期可经 {@link #withCheckpoint} 注入。 */
    protected SessionManager.Session checkpointSession;
    /** 每轮结束是否落盘检查点。 */
    protected boolean checkpointEveryTurn;
    /** 工具调用前中间件链（null = 不拦截；ShellGuard 等安全策略挂这里） */
    protected volatile com.openclaw.harness.middleware.MiddlewareChain middlewareChain;

    /** 事件系统：event → handlers（与 Python 版 on()/off()/_emit() 对应） */
    private final Map<String, List<Consumer<Object[]>>> eventHandlers = new LinkedHashMap<>();

    protected volatile boolean running;

    public MainLoop(BaseProvider provider, ToolRegistry tools, String systemPrompt,
                    int maxTurns, int maxTokensPerTurn, Long tokenBudget,
                    Consumer<TurnResult> onTurnComplete, Consumer<LoopResult> onLoopComplete,
                    com.openclaw.harness.cost.CostTracker costTracker,
                    com.openclaw.harness.tracer.Tracer tracer) {
        this(provider, tools, systemPrompt, maxTurns, maxTokensPerTurn, tokenBudget,
                onTurnComplete, onLoopComplete, costTracker, tracer, null, false, null, false);
    }

    public MainLoop(BaseProvider provider, ToolRegistry tools, String systemPrompt,
                    int maxTurns, int maxTokensPerTurn, Long tokenBudget,
                    Consumer<TurnResult> onTurnComplete, Consumer<LoopResult> onLoopComplete,
                    com.openclaw.harness.cost.CostTracker costTracker,
                    com.openclaw.harness.tracer.Tracer tracer,
                    ContextCompactor contextCompactor, boolean autoCompaction,
                    SessionManager.Session checkpointSession, boolean checkpointEveryTurn) {
        this.provider = provider;
        this.tools = tools;
        this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
        this.maxTurns = maxTurns <= 0 ? 50 : maxTurns;
        this.maxTokensPerTurn = maxTokensPerTurn <= 0 ? 8192 : maxTokensPerTurn;
        this.tokenBudget = tokenBudget;
        this.onTurnComplete = onTurnComplete;
        this.onLoopComplete = onLoopComplete;
        this.costTracker = costTracker;
        this.tracer = tracer;
        this.contextCompactor = contextCompactor;
        this.checkpointSession = checkpointSession;
        this.checkpointEveryTurn = checkpointEveryTurn;
        this.middlewareChain = null;
    }

    public MainLoop(BaseProvider provider, ToolRegistry tools, String systemPrompt,
                    int maxTurns, int maxTokensPerTurn, Long tokenBudget,
                    Consumer<TurnResult> onTurnComplete, Consumer<LoopResult> onLoopComplete,
                    com.openclaw.harness.cost.CostTracker costTracker,
                    com.openclaw.harness.tracer.Tracer tracer,
                    ContextCompactor contextCompactor, boolean autoCompaction,
                    SessionManager.Session checkpointSession, boolean checkpointEveryTurn,
                    com.openclaw.harness.middleware.MiddlewareChain middlewareChain) {
        this(provider, tools, systemPrompt, maxTurns, maxTokensPerTurn, tokenBudget,
                onTurnComplete, onLoopComplete, costTracker, tracer,
                contextCompactor, autoCompaction, checkpointSession, checkpointEveryTurn);
        this.middlewareChain = middlewareChain;
    }

    /**
     * 挂上中间件链（危险命令拦截等安全策略）。
     *
     * <p>原地注入并返回 this——保留子类（如 Cli 的匿名子类）已覆盖的方法。</p>
     */
    public MainLoop withMiddleware(com.openclaw.harness.middleware.MiddlewareChain chain) {
        this.middlewareChain = chain;
        return this;
    }

    /** 直接注入中间件链（子类装配用）。 */
    public MainLoop setMiddlewareChain(com.openclaw.harness.middleware.MiddlewareChain chain) {
        this.middlewareChain = chain;
        return this;
    }

    // ── 便捷构造 ─────────────────────────────────────────────

    public MainLoop(BaseProvider provider, ToolRegistry tools, String systemPrompt) {
        this(provider, tools, systemPrompt, 50, 8192, null, null, null, null, null);
    }

    /** 开启自动压缩（长任务第 1 道防线）。原地注入并返回 this。 */
    public MainLoop withCompaction(ContextCompactor compactor) {
        this.contextCompactor = compactor;
        return this;
    }

    /** 开启循环内检查点（崩溃续跑）。原地注入并返回 this。 */
    public MainLoop withCheckpoint(SessionManager.Session session, boolean everyTurn) {
        this.checkpointSession = session;
        this.checkpointEveryTurn = everyTurn;
        return this;
    }

    // ── 控制 ─────────────────────────────────────────────────

    /** 请求停止运行。 */
    public void stop() {
        this.running = false;
    }

    /** 注册事件处理器（返回 this 支持链式调用）。 */
    public MainLoop on(String event, Consumer<Object[]> handler) {
        eventHandlers.computeIfAbsent(event, k -> new ArrayList<>()).add(handler);
        return this;
    }

    /** 注销事件处理器；handler 为 null 时清空该事件全部处理器。 */
    public void off(String event, Consumer<Object[]> handler) {
        List<Consumer<Object[]>> handlers = eventHandlers.get(event);
        if (handlers == null) {
            return;
        }
        if (handler == null) {
            handlers.clear();
        } else {
            handlers.remove(handler);
        }
    }

    /** 触发事件（handler 异常不影响主流程）。 */
    protected void emit(String event, Object... args) {
        List<Consumer<Object[]>> handlers = eventHandlers.get(event);
        if (handlers == null) {
            return;
        }
        for (Consumer<Object[]> handler : new ArrayList<>(handlers)) {
            try {
                handler.accept(args);
            } catch (Exception e) {
                Log.error( "事件处理器 {0} 执行失败", e.toString());
            }
        }
    }

    // ── 主循环 ───────────────────────────────────────────────

    /**
     * 执行完整的 Agent 任务。
     *
     * @param userMessage 用户输入；null/空表示从检查点续跑（不追加新 user 消息）
     * @return LoopResult 包含最终结果和执行统计
     */
    public LoopResult run(String userMessage) {
        LoopStats stats = new LoopStats();
        List<Map<String, Object>> messages = initMessages(userMessage);
        running = true;

        try {
            for (int turn = 0; turn < maxTurns; turn++) {
                if (!running) {
                    return new LoopResult(LoopStatus.STOPPED, "任务已被用户停止", stats);
                }

                stats.setTurns(turn + 1);
                emit("turn_start", kv("turn", stats.getTurns()), kv("max_turns", maxTurns));

                long turnStart = System.currentTimeMillis();

                // ── Think 前：上下文自动压缩 ────────────────────
                messages = applyCompaction(messages);

                // ── Think：调用 LLM（支持时 token 级流式） ────────
                LLMResponse response = think(messages);

                if (response.getUsage() != null) {
                    stats.addTokens(response.getUsage().getTotalTokens());
                    double cost = 0.0;
                    if (costTracker != null) {
                        costTracker.recordUsage(provider.model(),
                                response.getUsage().getInputTokens(),
                                response.getUsage().getOutputTokens());
                        cost = costTracker.getTotalCost();
                    }
                    emit("token_update",
                            kv("prompt_tokens", response.getUsage().getInputTokens()),
                            kv("completion_tokens", response.getUsage().getOutputTokens()),
                            kv("cost", cost),
                            kv("total_tokens", response.getUsage().getTotalTokens()));
                }

                // Token 预算检查
                if (tokenBudget != null && stats.getTotalTokens() > tokenBudget) {
                    return new LoopResult(LoopStatus.MAX_TURNS_REACHED,
                            buildBudgetExceededMessage(stats), stats);
                }

                // ── 检查终止条件 ────────────────────────────────
                if (!response.hasToolCalls()) {
                    // 没有工具调用 → Agent 认为任务完成
                    return new LoopResult(LoopStatus.COMPLETED,
                            response.getContent() == null ? "" : response.getContent(), stats);
                }

                // ── Act：执行工具调用 ──────────────────────────
                messages.add(provider.toAssistantMessage(response));

                for (ToolCall call : response.getToolCalls()) {
                    emit("tool_call", kv("tool_name", call.getName()),
                            kv("arguments", call.getArgs().toString()));
                }

                List<Map<String, Object>> toolResults = executeToolsParallel(response.getToolCalls());
                stats.addToolCalls(response.getToolCalls().size());

                for (int i = 0; i < response.getToolCalls().size(); i++) {
                    ToolCall call = response.getToolCalls().get(i);
                    emit("tool_result", kv("tool_name", call.getName()),
                            kv("result", String.valueOf(toolResults.get(i).get("content"))));
                }

                for (Map<String, Object> r : toolResults) {
                    String content = String.valueOf(r.get("content"));
                    if (content.toLowerCase().contains("error")) {
                        stats.incrementErrorCount();
                    }
                }

                // ── Observe：将工具结果追加到历史 ──────────────
                messages.addAll(toolResults);

                // ── 检查点：每轮结束落盘（崩溃续跑） ────────────
                if (checkpointSession != null && checkpointEveryTurn) {
                    checkpointSession.saveCheckpoint(messages);
                    emit("checkpoint", kv("turn", stats.getTurns()),
                            kv("messages", messages.size()));
                }

                if (onTurnComplete != null) {
                    onTurnComplete.accept(new TurnResult(stats.getTurns(), response,
                            toolResults, (System.currentTimeMillis() - turnStart) / 1000.0));
                }
            }

            // 超过最大轮次
            return new LoopResult(LoopStatus.MAX_TURNS_REACHED,
                    "任务超过最大执行轮次，可能存在循环。", stats);

        } catch (Exception e) {
            stats.incrementErrorCount();
            LoopResult result = new LoopResult(LoopStatus.ERROR, e.getMessage(), stats, e);
            if (onLoopComplete != null) {
                onLoopComplete.accept(result);
            }
            return result;
        }
    }

    /**
     * Think 阶段：优先 token 级流式（发 token_delta 事件），否则普通 complete。
     */
    protected LLMResponse think(List<Map<String, Object>> messages) throws Exception {
        if (provider.supportsStreaming()) {
            return provider.completeStream(messages, tools.getDefinitions(),
                    maxTokensPerTurn, 0.0, delta -> emit("token_delta", kv("delta", delta)));
        }
        return provider.complete(messages, tools.getDefinitions(), maxTokensPerTurn, 0.0);
    }

    /**
     * Think 前自动压缩：用量比超阈值时阶梯降级（system + 摘要 + 最近 N 轮）。
     *
     * @return 压缩后的消息列表（未超阈值时原样返回）
     */
    protected List<Map<String, Object>> applyCompaction(List<Map<String, Object>> messages) {
        if (contextCompactor == null) {
            return messages;
        }
        double ratio = (Double) contextCompactor.estimate(messages).get("usage_ratio");
        if (ratio <= contextCompactor.compactionThreshold()) {
            return messages;
        }
        Log.info("上下文用量比 {0} 超阈值 {1}，触发压缩", ratio, contextCompactor.compactionThreshold());
        emit("compaction", kv("usage_ratio", ratio));
        List<Map<String, Object>> compacted = contextCompactor.compact(messages, provider);
        emit("compaction_done", kv("messages", compacted.size()));
        return compacted;
    }

    /**
     * 初始化消息历史（userMessage 为空时跳过 user 消息——检查点续跑语义）。
     */
    protected List<Map<String, Object>> initMessages(String userMessage) {
        List<Map<String, Object>> messages = new ArrayList<>();
        if (!systemPrompt.isEmpty()) {
            Map<String, Object> system = new LinkedHashMap<>();
            system.put("role", "system");
            system.put("content", systemPrompt);
            messages.add(system);
        }
        if (userMessage != null && !userMessage.isEmpty()) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("role", "user");
            user.put("content", userMessage);
            messages.add(user);
        }
        return messages;
    }

    /**
     * 并发执行多个工具调用（替代 Python 版 _execute_tools_parallel）。
     *
     * <p>互相独立的工具调用并发执行；互相依赖的不能并发。</p>
     */
    protected List<Map<String, Object>> executeToolsParallel(List<ToolCall> toolCalls) {
        List<Map<String, Object>> toolMessages = new ArrayList<>();
        if (toolCalls.isEmpty()) {
            return toolMessages;
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(toolCalls.size(), 10));
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (ToolCall call : toolCalls) {
                futures.add(pool.submit(() -> {
                    long start = System.currentTimeMillis();
                    String result;
                    try {
                        // 中间件拦截（ShellGuard 等）：拒绝时直接返回错误，不执行
                        if (middlewareChain != null) {
                            com.openclaw.harness.middleware.InterceptContext ctx =
                                    new com.openclaw.harness.middleware.InterceptContext(
                                            com.openclaw.harness.middleware.InterceptContext.Phase.PRE_TOOL_CALL);
                            ctx.setToolName(call.getName());
                            ctx.setToolArgs(call.getArgs());
                            com.openclaw.harness.middleware.InterceptResult rule = middlewareChain.apply(ctx);
                            result = rule.isAllowed()
                                    ? tools.dispatch(call.getName(), call.getArgs())
                                    : "工具被安全策略拦截: " + rule.getReason();
                        } else {
                            result = tools.dispatch(call.getName(), call.getArgs());
                        }
                    } catch (Exception e) {
                        result = "工具执行失败: " + e.getMessage();
                    }
                    Log.info(
                            "工具 {0} 完成，耗时 {1}ms", call.getName(),
                            (System.currentTimeMillis() - start));
                    return result;
                }));
            }
            for (ToolCall call : toolCalls) {
                String content;
                try {
                    content = futures.get(toolCalls.indexOf(call)).get();
                } catch (Exception e) {
                    content = "工具执行失败: " + e.getMessage();
                }
                toolMessages.add(provider.formatToolResult(call.getId(), content));
            }
        } finally {
            pool.shutdownNow();
        }
        return toolMessages;
    }

    /** Token 预算超限消息。 */
    protected String buildBudgetExceededMessage(LoopStats stats) {
        return "任务因 Token 预算超限而终止。\n"
                + "已执行 " + stats.getTurns() + " 轮，"
                + "消耗 " + stats.getTotalTokens() + " tokens，"
                + "调用 " + stats.getToolCalls() + " 次工具。\n"
                + "请优化任务或增加 Token 预算。";
    }

    private static Map<String, Object> kv(String key, Object value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }
}
