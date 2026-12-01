package com.multiagent.v2.service.trace;

import com.multiagent.v2.config.trace.AgentTraceProperties;
import com.multiagent.v2.config.trace.TraceSpan;
import com.multiagent.v2.entity.TaskExecutionEntity;
import com.multiagent.v2.repository.TaskExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 决策链录制器：按 threadId 累积模型/工具调用节点，达到阈值落库到
 * {@code t_task_execution_v2.execution_trace}，供事后复盘「哪一步开始跑偏」。
 *
 * <p>内存态按 threadId 隔离，进程重启不保留未落库部分（阈值较小，损失可控）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentTraceRecorder {

    private final AgentTraceProperties properties;
    private final TaskExecutionRepository taskExecutionRepository;

    private final Map<String, List<TraceSpan>> spansByThread = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> seqByThread = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> unflushedByThread = new ConcurrentHashMap<>();

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    // ── 模型调用 ────────────────────────────────────────────────

    public TraceSpan beginModel(String threadId, Long agentId, String agentName,
                                String model, int contextMessages, int availableTools) {
        TraceSpan span = newSpan(threadId, "MODEL", agentId, agentName, model);
        span.setContextMessages(contextMessages);
        span.setAvailableTools(availableTools);
        return span;
    }

    public void endModel(TraceSpan span, String actualModel,
                         Integer promptTokens, Integer completionTokens,
                         String outputText, String error) {
        if (span == null) {
            return;
        }
        span.setDurationMs(System.currentTimeMillis() - span.getStartAt());
        if (actualModel != null && !actualModel.isBlank()) {
            span.setName(actualModel);
        }
        span.setPromptTokens(promptTokens);
        span.setCompletionTokens(completionTokens);
        span.setTotalTokens(nvl(promptTokens) + nvl(completionTokens));
        span.setOutputSummary(truncate(outputText));
        if (error != null) {
            span.setStatus("error");
            span.setError(truncate(error));
        }
        commit(span);
    }

    // ── 工具调用 ────────────────────────────────────────────────

    public TraceSpan beginTool(String threadId, Long agentId, String agentName,
                               String toolName, String arguments) {
        TraceSpan span = newSpan(threadId, "TOOL", agentId, agentName, toolName);
        span.setInputSummary(truncate(arguments));
        return span;
    }

    public void endTool(TraceSpan span, String result, String error) {
        if (span == null) {
            return;
        }
        span.setDurationMs(System.currentTimeMillis() - span.getStartAt());
        span.setOutputSummary(truncate(result));
        if (error != null) {
            span.setStatus("error");
            span.setError(truncate(error));
        }
        commit(span);
    }

    // ── 查询与落库 ──────────────────────────────────────────────

    public List<TraceSpan> spans(String threadId) {
        if (threadId == null) {
            return List.of();
        }
        List<TraceSpan> spans = spansByThread.get(threadId);
        return spans == null ? List.of() : Collections.unmodifiableList(spans);
    }

    /** 渲染成人类可读的决策链文本 */
    public String render(String threadId) {
        List<TraceSpan> spans = spans(threadId);
        if (spans.isEmpty()) {
            return "";
        }
        return spans.stream().map(this::renderLine).collect(Collectors.joining("\n"));
    }

    private String renderLine(TraceSpan s) {
        StringBuilder sb = new StringBuilder();
        sb.append('[').append(s.getSeq()).append("] ");
        if ("MODEL".equals(s.getType())) {
            sb.append(s.getAgentName()).append(" model=").append(s.getName())
              .append(" ctx=").append(s.getContextMessages()).append("msgs")
              .append(" tools=").append(s.getAvailableTools())
              .append(" tokens=").append(s.getPromptTokens()).append('/').append(s.getCompletionTokens())
              .append(" ").append(s.getDurationMs()).append("ms");
        } else {
            sb.append(s.getAgentName()).append(" tool=").append(s.getName())
              .append(" ").append(s.getDurationMs()).append("ms");
        }
        if ("error".equals(s.getStatus())) {
            sb.append(" ERROR=").append(s.getError());
        } else if (s.getOutputSummary() != null && !s.getOutputSummary().isBlank()) {
            sb.append(" -> ").append(s.getOutputSummary());
        }
        return sb.toString();
    }

    /** 把内存态决策链写回任务执行记录 */
    public void flush(String threadId) {
        if (threadId == null) {
            return;
        }
        String rendered = render(threadId);
        if (rendered.isBlank()) {
            return;
        }
        try {
            List<TaskExecutionEntity> records = taskExecutionRepository.findByThreadId(threadId);
            if (records.isEmpty()) {
                return;
            }
            for (TaskExecutionEntity record : records) {
                record.setExecutionTrace(rendered);
                taskExecutionRepository.save(record);
            }
            unflushedByThread.getOrDefault(threadId, new AtomicInteger()).set(0);
        } catch (Exception e) {
            log.warn("[Trace] 决策链落库失败 threadId={}: {}", threadId, e.getMessage());
        }
    }

    /** 执行结束后清理内存态 */
    public void clear(String threadId) {
        if (threadId == null) {
            return;
        }
        spansByThread.remove(threadId);
        seqByThread.remove(threadId);
        unflushedByThread.remove(threadId);
    }

    // ── 内部 ────────────────────────────────────────────────────

    private TraceSpan newSpan(String threadId, String type, Long agentId, String agentName, String name) {
        TraceSpan span = new TraceSpan();
        span.setThreadId(threadId);
        span.setType(type);
        span.setAgentId(agentId);
        span.setAgentName(agentName);
        span.setName(name);
        span.setStartAt(System.currentTimeMillis());
        String key = threadKey(threadId);
        span.setSeq(seqByThread.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet());
        return span;
    }

    private void commit(TraceSpan span) {
        String key = threadKey(span.getThreadId());
        List<TraceSpan> list = spansByThread.computeIfAbsent(key, k -> Collections.synchronizedList(new ArrayList<>()));
        list.add(span);
        int max = Math.max(10, properties.getMaxSpansPerThread());
        while (list.size() > max) {
            list.remove(0);
        }
        if (!"__no_thread__".equals(key)) {
            int unflushed = unflushedByThread.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
            int every = Math.max(1, properties.getFlushEvery());
            if (unflushed >= every) {
                unflushedByThread.get(key).set(0);
                flush(key);
            }
        }
    }

    private String threadKey(String threadId) {
        return threadId == null || threadId.isBlank() ? "__no_thread__" : threadId;
    }

    private String truncate(String text) {
        if (text == null) {
            return null;
        }
        int max = Math.max(20, properties.getSummaryLength());
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max) + "...";
    }

    private int nvl(Integer v) {
        return v == null ? 0 : v;
    }
}
