package com.multiagent.v2.config.agent;

import cn.hutool.json.JSONUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.MessageAggregator;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.util.Map;

/**
 * 流式拦截 ChatModel。
 *
 * <p>ReactAgent 内部走的是 {@link #call(Prompt)}（阻塞式），而前端需要逐个 token 推送。
 * 本类把 call() 转成一次 stream() 调用，边推 SSE 边用 Spring AI 官方
 * {@link MessageAggregator} 把分片聚合成完整 ChatResponse 返回。</p>
 *
 * <p><b>注意</b>：旧实现是「先 stream 一遍、再 call 一遍」，同一请求打两次上游 API，
 * token 双倍计费且工具调用可能被重复触发。现已改为单次调用。</p>
 */
@Slf4j
public class StreamInterceptingChatModel implements ChatModel {

    private final ChatModel delegate;
    private final SseEmitter emitter;
    private final String agentName;
    private final Long agentId;
    private final String threadId;

    public StreamInterceptingChatModel(ChatModel delegate, SseEmitter emitter, String agentName, Long agentId) {
        this(delegate, emitter, agentName, agentId, null);
    }

    public StreamInterceptingChatModel(ChatModel delegate, SseEmitter emitter,
                                       String agentName, Long agentId, String threadId) {
        this.delegate = delegate;
        this.emitter = emitter;
        this.agentName = agentName;
        this.agentId = agentId;
        this.threadId = threadId;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        try {
            ChatResponse aggregated = new MessageAggregator()
                    .aggregate(delegate.stream(prompt), chunk -> {
                        String token = extractToken(chunk);
                        if (token != null && !token.isEmpty()) {
                            sendTokenEvent(token);
                        }
                    })
                    .blockLast();

            if (aggregated != null) {
                return aggregated;
            }
            log.warn("[StreamInterceptor] 聚合结果为空，回退为原始 call()，agent={}", agentName);
        } catch (Exception e) {
            log.error("[StreamInterceptor] 流式聚合失败，回退为原始 call()，agent={}", agentName, e);
        }
        return delegate.call(prompt);
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return delegate.stream(prompt)
                .doOnNext(chunk -> {
                    String token = extractToken(chunk);
                    if (token != null && !token.isEmpty()) {
                        sendTokenEvent(token);
                    }
                });
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return delegate.getDefaultOptions();
    }

    private String extractToken(ChatResponse chatResponse) {
        try {
            if (chatResponse == null || chatResponse.getResults() == null || chatResponse.getResults().isEmpty()) {
                return null;
            }
            var result = chatResponse.getResults().get(0);
            if (result == null || result.getOutput() == null) {
                return null;
            }
            AssistantMessage output = result.getOutput();
            // 有工具调用的分片不推送为 token，避免前端出现乱码片段
            if (output.hasToolCalls()) {
                return null;
            }
            return output.getText();
        } catch (Exception e) {
            log.warn("[StreamInterceptor] 提取 token 失败: {}", e.getMessage());
            return null;
        }
    }

    private void sendTokenEvent(String token) {
        try {
            Map<String, Object> payload = threadId != null
                    ? Map.of("threadId", threadId, "agentId", agentId, "agentName", agentName, "token", token)
                    : Map.of("agentId", agentId, "agentName", agentName, "token", token);
            emitter.send(SseEmitter.event().name("token").data(JSONUtil.toJsonStr(payload)));
        } catch (Exception e) {
            // 客户端断开是常态，降级为 debug
            log.debug("[StreamInterceptor] 发送 SSE token 失败: {}", e.getMessage());
        }
    }
}
