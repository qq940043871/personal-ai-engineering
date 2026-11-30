package com.openclaw.harness.provider;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * LLM Provider 抽象基类（Python 版 harness/provider/base.py 的 BaseProvider）。
 *
 * <p>策略+工厂抽象：所有模型（claude / openai / doubao / qwen / deepseek / spark /
 * volcengine_plan）都实现这个接口，由 {@link ProviderFactory} 按类型创建。</p>
 */
public interface BaseProvider {

    /** 当前模型名（供成本追踪使用）。 */
    String model();

    /**
     * 调用 LLM 获取响应。
     *
     * @param messages   对话历史（统一格式）
     * @param tools      工具定义列表（可为 null）
     * @param maxTokens  最大输出 Token 数
     * @param temperature 采样温度
     */
    LLMResponse complete(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                         int maxTokens, double temperature) throws Exception;

    /** 将工具执行结果格式化为 messages 中的消息（不同 API 格式不同）。 */
    Map<String, Object> formatToolResult(String toolCallId, String content);

    /** 将 LLMResponse 转换为 assistant 消息格式。 */
    Map<String, Object> toAssistantMessage(LLMResponse response);

    /** 是否支持 Extended Thinking（Claude 重写为 true）。 */
    default boolean supportsThinking() {
        return false;
    }

    /** 是否支持 token 级流式输出（OpenAI 兼容 / Claude 均支持）。 */
    default boolean supportsStreaming() {
        return false;
    }

    /**
     * 流式调用 LLM：每收到一段文本 delta 调一次 onDelta。
     *
     * @return 与 {@link #complete} 相同的统一响应（累积完成）
     */
    default LLMResponse completeStream(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                        int maxTokens, double temperature, Consumer<String> onDelta) throws Exception {
        throw new UnsupportedOperationException("Provider 不支持流式: " + model());
    }
}
