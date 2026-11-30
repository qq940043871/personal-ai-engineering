package com.openclaw.harness.loop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.openclaw.harness.compactor.ContextCompactor;
import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.tools.ToolRegistry;

/**
 * 有状态的 Main Loop（Python 版 StatefulMainLoop）——维护跨任务对话历史。
 */
public class StatefulMainLoop extends MainLoop {

    /** 持久化对话历史（跨 run() 调用保留）。 */
    private final List<Map<String, Object>> persistentMessages = new ArrayList<>();

    public StatefulMainLoop(BaseProvider provider, ToolRegistry tools, String systemPrompt,
                            int maxTurns, int maxTokensPerTurn, Long tokenBudget,
                            java.util.function.Consumer<TurnResult> onTurnComplete,
                            java.util.function.Consumer<LoopResult> onLoopComplete,
                            com.openclaw.harness.cost.CostTracker costTracker,
                            com.openclaw.harness.tracer.Tracer tracer) {
        super(provider, tools, systemPrompt, maxTurns, maxTokensPerTurn, tokenBudget,
                onTurnComplete, onLoopComplete, costTracker, tracer);
    }

    public StatefulMainLoop(BaseProvider provider, ToolRegistry tools, String systemPrompt) {
        super(provider, tools, systemPrompt);
    }

    /**
     * 全参构造（自动压缩 + 中间件 + 检查点；Web 装配用）。
     * fluent 复制（withCompaction/withMiddleware）会丢失子类状态，故装配走这个构造。
     */
    public StatefulMainLoop(BaseProvider provider, ToolRegistry tools, String systemPrompt,
                            int maxTurns, int maxTokensPerTurn, Long tokenBudget,
                            java.util.function.Consumer<TurnResult> onTurnComplete,
                            java.util.function.Consumer<LoopResult> onLoopComplete,
                            com.openclaw.harness.cost.CostTracker costTracker,
                            com.openclaw.harness.tracer.Tracer tracer,
                            ContextCompactor contextCompactor,
                            com.openclaw.harness.middleware.MiddlewareChain middlewareChain) {
        super(provider, tools, systemPrompt, maxTurns, maxTokensPerTurn, tokenBudget,
                onTurnComplete, onLoopComplete, costTracker, tracer,
                contextCompactor, contextCompactor != null, null, false);
        setMiddlewareChain(middlewareChain);
    }

    public List<Map<String, Object>> getPersistentMessages() {
        return new ArrayList<>(persistentMessages);
    }

    public void setPersistentMessages(List<Map<String, Object>> messages) {
        this.persistentMessages.clear();
        if (messages != null) {
            this.persistentMessages.addAll(messages);
        }
    }

    @Override
    public LoopResult run(String userMessage) {
        LoopStats stats = new LoopStats();
        List<Map<String, Object>> messages = new ArrayList<>(persistentMessages);
        if (messages.isEmpty() && !systemPrompt.isEmpty()) {
            messages.add(systemMessage());
        }
        Map<String, Object> userMessageMap = new LinkedHashMap<>();
        userMessageMap.put("role", "user");
        userMessageMap.put("content", userMessage);
        messages.add(userMessageMap);

        // 保存当前持久历史长度（用于出错回滚）
        final int originalPersistentCount = persistentMessages.size();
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

                // ── Think（支持时 token 级流式） ──────────────────
                com.openclaw.harness.provider.LLMResponse response = think(messages);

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

                if (tokenBudget != null && stats.getTotalTokens() > tokenBudget) {
                    LoopResult result = new LoopResult(LoopStatus.MAX_TURNS_REACHED,
                            buildBudgetExceededMessage(stats), stats);
                    if (onLoopComplete != null) {
                        onLoopComplete.accept(result);
                    }
                    return result;
                }

                // ── 检查终止条件 ────────────────────────────────
                if (!response.hasToolCalls()) {
                    messages.add(provider.toAssistantMessage(response));
                    persistentMessages.clear();
                    persistentMessages.addAll(messages);
                    LoopResult result = new LoopResult(LoopStatus.COMPLETED,
                            response.getContent() == null ? "" : response.getContent(), stats);
                    if (onLoopComplete != null) {
                        onLoopComplete.accept(result);
                    }
                    return result;
                }

                // ── Act ────────────────────────────────────────
                messages.add(provider.toAssistantMessage(response));

                for (com.openclaw.harness.provider.ToolCall call : response.getToolCalls()) {
                    emit("tool_call", kv("tool_name", call.getName()),
                            kv("arguments", call.getArgs().toString()));
                }

                List<Map<String, Object>> toolResults = executeToolsParallel(response.getToolCalls());
                stats.addToolCalls(response.getToolCalls().size());

                for (int i = 0; i < response.getToolCalls().size(); i++) {
                    com.openclaw.harness.provider.ToolCall call = response.getToolCalls().get(i);
                    emit("tool_result", kv("tool_name", call.getName()),
                            kv("result", String.valueOf(toolResults.get(i).get("content"))));
                }

                for (Map<String, Object> r : toolResults) {
                    String content = String.valueOf(r.get("content"));
                    if (content.toLowerCase().contains("error")) {
                        stats.incrementErrorCount();
                    }
                }

                // ── Observe ────────────────────────────────────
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

            // 超过最大轮次（仍保存历史）
            persistentMessages.clear();
            persistentMessages.addAll(messages);
            LoopResult result = new LoopResult(LoopStatus.MAX_TURNS_REACHED,
                    "任务超过最大执行轮次，可能存在循环。", stats);
            if (onLoopComplete != null) {
                onLoopComplete.accept(result);
            }
            return result;

        } catch (Exception e) {
            stats.incrementErrorCount();
            // 出错时回滚到原始持久历史长度
            while (persistentMessages.size() > originalPersistentCount) {
                persistentMessages.remove(persistentMessages.size() - 1);
            }
            LoopResult result = new LoopResult(LoopStatus.ERROR, e.getMessage(), stats, e);
            if (onLoopComplete != null) {
                onLoopComplete.accept(result);
            }
            return result;
        }
    }

    private Map<String, Object> systemMessage() {
        Map<String, Object> system = new LinkedHashMap<>();
        system.put("role", "system");
        system.put("content", systemPrompt);
        return system;
    }

    private static Map<String, Object> kv(String key, Object value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }
}
