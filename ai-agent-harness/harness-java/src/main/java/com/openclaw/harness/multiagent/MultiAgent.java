package com.openclaw.harness.multiagent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.openclaw.harness.cost.CostTracker;
import com.openclaw.harness.loop.LoopStatus;
import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.subagent.Subagent;
import com.openclaw.harness.tools.ToolRegistry;
import com.openclaw.harness.tracer.Tracer;

/**
 * Multi-Agent 协同系统（Python 版 harness/multi_agent.py 的核心子集）。
 *
 * <p>主智能体（Orchestrator）用廉价模型做任务规划与调度；子智能体（Worker）按职责分工，
 * 上下文隔离、结果压缩回传。Java 版用线程池并发执行子智能体。</p>
 */
public class MultiAgent {

    /** 子智能体角色 */
    public enum Role {
        PLANNER,      // 规划（主智能体）
        EXPLORER,     // 探索代码库
        DEBUGGER,     // 调试
        REFACTORER,   // 重构
        REVIEWER      // 审查
    }

    /** 子智能体定义 */
    public static class WorkerSpec {
        private final Role role;
        private final String name;
        private final String systemPrompt;
        private final List<String> toolWhitelist;

        public WorkerSpec(Role role, String name, String systemPrompt, List<String> toolWhitelist) {
            this.role = role;
            this.name = name;
            this.systemPrompt = systemPrompt;
            this.toolWhitelist = toolWhitelist == null ? new ArrayList<>() : new ArrayList<>(toolWhitelist);
        }

        public Role getRole() {
            return role;
        }

        public String getName() {
            return name;
        }

        public String getSystemPrompt() {
            return systemPrompt;
        }

        public List<String> getToolWhitelist() {
            return toolWhitelist;
        }
    }

    /** 编排结果 */
    public static class OrchestrationResult {
        private final String plan;
        private final Map<String, String> workerResults;
        private final String summary;
        private final LoopStatus status;

        public OrchestrationResult(String plan, Map<String, String> workerResults,
                                   String summary, LoopStatus status) {
            this.plan = plan;
            this.workerResults = workerResults;
            this.summary = summary;
            this.status = status;
        }

        public String getPlan() {
            return plan;
        }

        public Map<String, String> getWorkerResults() {
            return workerResults;
        }

        public String getSummary() {
            return summary;
        }

        public LoopStatus getStatus() {
            return status;
        }
    }

    private final BaseProvider plannerProvider;   // 规划用模型
    private final BaseProvider workerProvider;    // 干活用模型
    private final ToolRegistry tools;
    private final CostTracker costTracker;
    private final Tracer tracer;
    private final List<WorkerSpec> workers = new ArrayList<>();
    private final int workerTimeoutSeconds;

    public MultiAgent(BaseProvider plannerProvider, BaseProvider workerProvider,
                      ToolRegistry tools, CostTracker costTracker, Tracer tracer) {
        this(plannerProvider, workerProvider, tools, costTracker, tracer, 300);
    }

    public MultiAgent(BaseProvider plannerProvider, BaseProvider workerProvider,
                      ToolRegistry tools, CostTracker costTracker, Tracer tracer,
                      int workerTimeoutSeconds) {
        this.plannerProvider = plannerProvider;
        this.workerProvider = workerProvider;
        this.tools = tools;
        this.costTracker = costTracker;
        this.tracer = tracer;
        this.workerTimeoutSeconds = workerTimeoutSeconds;
    }

    public MultiAgent addWorker(WorkerSpec spec) {
        workers.add(spec);
        return this;
    }

    /**
     * 编排：规划 → 分发子任务（并发）→ 汇总摘要。
     *
     * @param userMessage 用户任务
     * @return 编排结果
     */
    public OrchestrationResult orchestrate(String userMessage) {
        // ── 阶段 1：规划 ──────────────────────────────────────
        String plan = plan(userMessage);
        Map<String, String> tasks = splitTasks(plan, workers.size());

        // ── 阶段 2：并发执行子智能体 ──────────────────────────
        Map<String, String> workerResults = new LinkedHashMap<>();
        if (workers.isEmpty() || tasks.isEmpty()) {
            return new OrchestrationResult(plan, workerResults, userMessage, LoopStatus.COMPLETED);
        }

        ExecutorService pool = Executors.newFixedThreadPool(Math.min(workers.size(), 4));
        try {
            List<Future<Map.Entry<String, String>>> futures = new ArrayList<>();
            Subagent subagent = new Subagent(workerProvider, tools, costTracker, tracer,
                    workerTimeoutSeconds);
            int i = 0;
            for (WorkerSpec worker : workers) {
                if (i >= tasks.size()) {
                    break;
                }
                final String task = tasks.get(i++);
                final WorkerSpec spec = worker;
                futures.add(pool.submit((Callable<Map.Entry<String, String>>) () -> {
                    Subagent.DelegatedTask delegated = new Subagent.DelegatedTask(
                            spec.getRole().name().toLowerCase(), task,
                            new LinkedHashMap<>(), spec.getToolWhitelist());
                    Subagent.DelegationResult result = subagent.delegate(delegated,
                            description -> spec.getSystemPrompt() + "\n任务: " + description);
                    return new java.util.AbstractMap.SimpleEntry<>(
                            spec.getName(), result.isSuccess() ? result.getResult() : "[失败] " + result.getError());
                }));
            }
            for (Future<Map.Entry<String, String>> future : futures) {
                try {
                    Map.Entry<String, String> entry = future.get();
                    workerResults.put(entry.getKey(), entry.getValue());
                } catch (Exception e) {
                    workerResults.put("worker", "[异常] " + e.getMessage());
                }
            }
        } finally {
            pool.shutdownNow();
        }

        // ── 阶段 3：汇总摘要 ──────────────────────────────────
        String summary = summarize(userMessage, plan, workerResults);
        return new OrchestrationResult(plan, workerResults, summary, LoopStatus.COMPLETED);
    }

    /** 规划：主智能体把任务拆成子任务清单（JSON 列表）。 */
    protected String plan(String userMessage) {
        String instruction = "你是任务编排器。请把以下任务拆解为子任务清单，"
                + "输出 JSON 字符串数组（每项一句简短描述），不要其他内容。\n任务: " + userMessage;
        List<Map<String, Object>> messages = new ArrayList<>();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("role", "user");
        user.put("content", instruction);
        messages.add(user);

        try {
            com.openclaw.harness.provider.LLMResponse response =
                    plannerProvider.complete(messages, null, 2048, 0.0);
            String content = response.getContent();
            if (content == null) {
                return "[" + userMessage + "]";
            }
            // 提取 JSON 数组
            int start = content.indexOf('[');
            int end = content.lastIndexOf(']');
            if (start >= 0 && end > start) {
                return content.substring(start, end + 1);
            }
            return "[" + userMessage + "]";
        } catch (Exception e) {
            return "[" + userMessage + "]";
        }
    }

    /** 从规划 JSON 中拆出子任务（失败时退化为单个任务）。 */
    @SuppressWarnings("unchecked")
    protected Map<String, String> splitTasks(String plan, int workerCount) {
        Map<String, String> tasks = new LinkedHashMap<>();
        try {
            List<String> list = com.openclaw.harness.util.Json.mapper()
                    .readValue(plan, List.class);
            int i = 0;
            for (Object item : list) {
                tasks.put("task-" + (i++), String.valueOf(item));
            }
            return tasks;
        } catch (Exception e) {
            tasks.put("task-0", plan);
            return tasks;
        }
    }

    /** 汇总：主智能体把子智能体结果压缩成最终结论。 */
    protected String summarize(String userMessage, String plan, Map<String, String> workerResults) {
        StringBuilder sb = new StringBuilder();
        sb.append("任务: ").append(userMessage).append("\n\n规划:\n").append(plan).append("\n\n");
        for (Map.Entry<String, String> entry : workerResults.entrySet()) {
            sb.append("【").append(entry.getKey()).append("】\n").append(entry.getValue()).append("\n\n");
        }
        String instruction = "你是汇总器。请基于以上子任务结果给出最终简明结论。\n\n" + sb;
        List<Map<String, Object>> messages = new ArrayList<>();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("role", "user");
        user.put("content", instruction);
        messages.add(user);

        try {
            com.openclaw.harness.provider.LLMResponse response =
                    plannerProvider.complete(messages, null, 2048, 0.0);
            return response.getContent();
        } catch (Exception e) {
            return sb.toString();
        }
    }
}
