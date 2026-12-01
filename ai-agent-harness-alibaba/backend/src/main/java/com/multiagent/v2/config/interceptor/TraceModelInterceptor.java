package com.multiagent.v2.config.interceptor;

import com.alibaba.cloud.ai.graph.agent.interceptor.ModelCallHandler;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelInterceptor;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelRequest;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelResponse;
import com.multiagent.v2.config.trace.TraceSpan;
import com.multiagent.v2.service.trace.AgentTraceRecorder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;

/**
 * 模型调用节点录制：记录上下文规模、可用工具数、token 用量、耗时与输出摘要。
 */
@Slf4j
public class TraceModelInterceptor extends ModelInterceptor {

    private final AgentTraceRecorder recorder;
    private final String threadId;
    private final Long agentId;
    private final String agentName;

    public TraceModelInterceptor(AgentTraceRecorder recorder, String threadId, Long agentId, String agentName) {
        this.recorder = recorder;
        this.threadId = threadId;
        this.agentId = agentId;
        this.agentName = agentName;
    }

    @Override
    public String getName() {
        return "trace_model_interceptor";
    }

    @Override
    public ModelResponse interceptModel(ModelRequest request, ModelCallHandler handler) {
        if (recorder == null || !recorder.isEnabled()) {
            return handler.call(request);
        }
        int messageCount = request.getMessages() == null ? 0 : request.getMessages().size();
        int toolCount = (request.getTools() == null ? 0 : request.getTools().size())
                + (request.getDynamicToolCallbacks() == null ? 0 : request.getDynamicToolCallbacks().size());

        TraceSpan span = recorder.beginModel(threadId, agentId, agentName, null, messageCount, toolCount);
        try {
            ModelResponse response = handler.call(request);
            Integer promptTokens = null;
            Integer completionTokens = null;
            String model = null;
            String text = null;

            ChatResponse chatResponse = response == null ? null : response.getChatResponse();
            if (chatResponse != null) {
                if (chatResponse.getMetadata() != null) {
                    model = chatResponse.getMetadata().getModel();
                    Usage usage = chatResponse.getMetadata().getUsage();
                    if (usage != null) {
                        promptTokens = usage.getPromptTokens();
                        completionTokens = usage.getCompletionTokens();
                    }
                }
                if (chatResponse.getResult() != null && chatResponse.getResult().getOutput() != null) {
                    text = chatResponse.getResult().getOutput().getText();
                    if ((text == null || text.isBlank()) && chatResponse.getResult().getOutput().hasToolCalls()) {
                        text = "[tool_calls] " + chatResponse.getResult().getOutput().getToolCalls().size() + " 个";
                    }
                }
            }
            recorder.endModel(span, model, promptTokens, completionTokens, text, null);
            return response;
        } catch (RuntimeException e) {
            recorder.endModel(span, null, null, null, null, e.getMessage());
            throw e;
        }
    }
}
