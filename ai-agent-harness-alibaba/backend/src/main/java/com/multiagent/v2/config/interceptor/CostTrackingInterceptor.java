package com.multiagent.v2.config.interceptor;

import com.alibaba.cloud.ai.graph.agent.hook.TokenCounter;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelCallHandler;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelInterceptor;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelRequest;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelResponse;
import com.multiagent.v2.service.cost.CostTrackingService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;

/**
 * 成本拦截器：取上游 usage 折算金额；上游未返回 usage（流式常见）时按字符数估算并标记。
 */
@Slf4j
public class CostTrackingInterceptor extends ModelInterceptor {

    private final CostTrackingService costTrackingService;
    private final String threadId;
    private final Long agentId;
    private final String agentName;
    private final String fallbackModel;

    private final TokenCounter promptEstimator = TokenCounter.approximateMsgCounter();

    public CostTrackingInterceptor(CostTrackingService costTrackingService, String threadId,
                                   Long agentId, String agentName, String fallbackModel) {
        this.costTrackingService = costTrackingService;
        this.threadId = threadId;
        this.agentId = agentId;
        this.agentName = agentName;
        this.fallbackModel = fallbackModel;
    }

    @Override
    public String getName() {
        return "cost_tracking_interceptor";
    }

    @Override
    public ModelResponse interceptModel(ModelRequest request, ModelCallHandler handler) {
        long start = System.currentTimeMillis();
        ModelResponse response;
        try {
            response = handler.call(request);
        } catch (RuntimeException e) {
            throw e;
        }
        long latency = System.currentTimeMillis() - start;

        Integer promptTokens = null;
        Integer completionTokens = null;
        String model = fallbackModel;
        String text = null;
        boolean estimated = false;

        ChatResponse chatResponse = response == null ? null : response.getChatResponse();
        if (chatResponse != null) {
            if (chatResponse.getMetadata() != null) {
                String modelFromResponse = chatResponse.getMetadata().getModel();
                if (modelFromResponse != null && !modelFromResponse.isBlank()) {
                    model = modelFromResponse;
                }
                Usage usage = chatResponse.getMetadata().getUsage();
                if (usage != null) {
                    promptTokens = usage.getPromptTokens();
                    completionTokens = usage.getCompletionTokens();
                }
            }
            if (chatResponse.getResult() != null && chatResponse.getResult().getOutput() != null) {
                text = chatResponse.getResult().getOutput().getText();
            }
        }

        if (promptTokens == null || promptTokens == 0) {
            promptTokens = promptEstimator.countTokens(request.getMessages());
            estimated = true;
        }
        if (completionTokens == null || completionTokens == 0) {
            completionTokens = text == null ? 0 : Math.max(1, text.length() / 3);
            estimated = true;
        }

        costTrackingService.recordModelCall(threadId, agentId, agentName, model,
                promptTokens, completionTokens, latency, estimated);
        return response;
    }
}
