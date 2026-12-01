package com.multiagent.v2.config.interceptor;

import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallHandler;
import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallRequest;
import com.alibaba.cloud.ai.graph.agent.interceptor.ToolCallResponse;
import com.alibaba.cloud.ai.graph.agent.interceptor.ToolInterceptor;
import com.multiagent.v2.config.trace.TraceSpan;
import com.multiagent.v2.service.trace.AgentTraceRecorder;
import lombok.extern.slf4j.Slf4j;

/**
 * 工具调用节点录制：记录工具名、参数、结果长度、耗时与失败原因。
 */
@Slf4j
public class TraceToolInterceptor extends ToolInterceptor {

    private final AgentTraceRecorder recorder;
    private final String threadId;
    private final Long agentId;
    private final String agentName;

    public TraceToolInterceptor(AgentTraceRecorder recorder, String threadId, Long agentId, String agentName) {
        this.recorder = recorder;
        this.threadId = threadId;
        this.agentId = agentId;
        this.agentName = agentName;
    }

    @Override
    public String getName() {
        return "trace_tool_interceptor";
    }

    @Override
    public ToolCallResponse interceptToolCall(ToolCallRequest request, ToolCallHandler handler) {
        if (recorder == null || !recorder.isEnabled()) {
            return handler.call(request);
        }
        TraceSpan span = recorder.beginTool(threadId, agentId, agentName,
                request.getToolName(), request.getArguments());
        try {
            ToolCallResponse response = handler.call(request);
            boolean failed = response != null && response.isError();
            recorder.endTool(span,
                    response == null ? null : response.getResult(),
                    failed ? safeResult(response) : null);
            return response;
        } catch (RuntimeException e) {
            recorder.endTool(span, null, e.getMessage());
            throw e;
        }
    }

    private String safeResult(ToolCallResponse response) {
        try {
            return response.getResult();
        } catch (Exception e) {
            return "工具返回错误";
        }
    }
}
