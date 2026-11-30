package com.openclaw.harness.subagent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.openclaw.harness.cost.CostTracker;
import com.openclaw.harness.loop.LoopResult;
import com.openclaw.harness.loop.MainLoop;
import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.tools.ToolRegistry;
import com.openclaw.harness.tracer.Tracer;

/**
 * Subagent（Python 版 harness/subagent.py 的核心子集）。
 *
 * <p>任务委派与隔离：子智能体拥有独立上下文与裁剪后的工具集，结果摘要后回传主智能体。</p>
 */
public class Subagent {

    /** 子智能体状态 */
    public enum State {
        CREATED, INITIALIZING, RUNNING, WAITING_APPROVAL, COMPLETED, FAILED, CANCELLED, TIMEOUT
    }

    /** 任务优先级 */
    public enum Priority {
        LOW(0), NORMAL(1), HIGH(2), CRITICAL(3);

        private final int value;

        Priority(int value) {
            this.value = value;
        }

        public int value() {
            return value;
        }
    }

    /** 委派任务 */
    public static class DelegatedTask {
        private final String id;
        private final String taskType; // exploration / debugging / refactor / analysis
        private final String description;
        private final Map<String, Object> context;
        private final List<String> toolWhitelist;

        public DelegatedTask(String taskType, String description,
                             Map<String, Object> context, List<String> toolWhitelist) {
            this.id = UUID.randomUUID().toString().substring(0, 8);
            this.taskType = taskType;
            this.description = description;
            this.context = context == null ? new LinkedHashMap<>() : new LinkedHashMap<>(context);
            this.toolWhitelist = toolWhitelist == null ? new ArrayList<>() : new ArrayList<>(toolWhitelist);
        }

        public String getId() {
            return id;
        }

        public String getTaskType() {
            return taskType;
        }

        public String getDescription() {
            return description;
        }

        public Map<String, Object> getContext() {
            return context;
        }

        public List<String> getToolWhitelist() {
            return toolWhitelist;
        }
    }

    /** 委派结果 */
    public static class DelegationResult {
        private final String taskId;
        private final State state;
        private final String result;
        private final String error;

        public DelegationResult(String taskId, State state, String result, String error) {
            this.taskId = taskId;
            this.state = state;
            this.result = result;
            this.error = error;
        }

        public boolean isSuccess() {
            return state == State.COMPLETED;
        }

        public String getTaskId() {
            return taskId;
        }

        public State getState() {
            return state;
        }

        public String getResult() {
            return result;
        }

        public String getError() {
            return error;
        }
    }

    private final BaseProvider provider;
    private final ToolRegistry masterTools;
    private final CostTracker costTracker;
    private final Tracer tracer;
    private final int timeoutSeconds;

    public Subagent(BaseProvider provider, ToolRegistry masterTools,
                    CostTracker costTracker, Tracer tracer, int timeoutSeconds) {
        this.provider = provider;
        this.masterTools = masterTools;
        this.costTracker = costTracker;
        this.tracer = tracer;
        this.timeoutSeconds = timeoutSeconds <= 0 ? 300 : timeoutSeconds;
    }

    /**
     * 执行一个委派任务：裁剪工具集 → 独立 MainLoop → 结果摘要回传。
     *
     * @param systemPromptBuilder 子智能体 system prompt 构建器（接收任务描述与上下文）
     */
    public DelegationResult delegate(DelegatedTask task,
                                     java.util.function.Function<String, String> systemPromptBuilder) {
        long start = System.currentTimeMillis();
        State state = State.RUNNING;

        // 裁剪工具集：只加载任务白名单中的工具
        ToolRegistry subagentTools = new ToolRegistry();
        if (task.getToolWhitelist().isEmpty()) {
            for (com.openclaw.harness.tools.ToolDefinition def : masterTools.all()) {
                subagentTools.register(def);
            }
        } else {
            for (com.openclaw.harness.tools.ToolDefinition def : masterTools.all()) {
                if (task.getToolWhitelist().contains(def.getName())) {
                    subagentTools.register(def);
                }
            }
        }

        String systemPrompt = systemPromptBuilder.apply(task.getDescription());
        MainLoop subLoop = new MainLoop(provider, subagentTools, systemPrompt, 20, 4096,
                null, null, null, costTracker, tracer);

        try {
            // 超时控制
            final MainLoop loop = subLoop;
            final LoopResult[] resultHolder = new LoopResult[1];
            Thread worker = new Thread(() -> resultHolder[0] = loop.run(task.getDescription()));
            worker.start();
            worker.join(timeoutSeconds * 1000L);
            if (worker.isAlive()) {
                worker.interrupt();
                return new DelegationResult(task.getId(), State.TIMEOUT,
                        null, "子任务超时（" + timeoutSeconds + "s）");
            }

            LoopResult result = resultHolder[0];
            if (result == null) {
                return new DelegationResult(task.getId(), State.FAILED, null, "子任务无结果");
            }
            if (result.isSuccess()) {
                state = State.COMPLETED;
                // 结果压缩回传：父智能体上下文只收摘要，不收全量（省父上下文）
                String reported = result.getContent();
                if (reported != null && reported.length() > RESULT_SUMMARY_THRESHOLD) {
                    String summary = summarizeResult(reported);
                    if (summary != null) {
                        reported = summary + "\n[子任务全量结果 " + reported.length()
                                + " 字符已压缩，父上下文只保留摘要]";
                    }
                }
                return new DelegationResult(task.getId(), state, reported, null);
            }
            state = State.FAILED;
            return new DelegationResult(task.getId(), state, null, result.getContent());

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new DelegationResult(task.getId(), State.CANCELLED, null, "委派被中断");
        } catch (Exception e) {
            return new DelegationResult(task.getId(), State.FAILED, null, e.getMessage());
        }
    }

    /** 超过该长度才触发摘要压缩。 */
    private static final int RESULT_SUMMARY_THRESHOLD = 600;

    /** 用模型把子任务全量结果压成摘要（失败时原样返回）。 */
    protected String summarizeResult(String content) {
        try {
            String instruction = "请把以下子任务结果压缩成不超过 300 字的摘要，保留关键结论与文件路径：\n\n" + content;
            List<Map<String, Object>> messages = new ArrayList<>();
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("role", "user");
            user.put("content", instruction);
            messages.add(user);
            com.openclaw.harness.provider.LLMResponse response =
                    provider.complete(messages, null, 512, 0.0);
            return response.getContent() == null ? null : response.getContent().trim();
        } catch (Exception e) {
            return null;
        }
    }

    /** 便捷方法：标准委派（system prompt = 任务类型说明 + 上下文 JSON）。 */
    public DelegationResult delegate(DelegatedTask task) {
        return delegate(task, description -> {
            StringBuilder sb = new StringBuilder();
            sb.append("你是被委派的子智能体（任务类型: ").append(task.getTaskType()).append("）。\n");
            sb.append("任务: ").append(description).append("\n");
            if (!task.getContext().isEmpty()) {
                sb.append("上下文: ").append(task.getContext()).append("\n");
            }
            sb.append("完成任务后简明汇报结果，不要冗长。");
            return sb.toString();
        });
    }
}
