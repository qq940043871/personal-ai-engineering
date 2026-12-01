package com.multiagent.v2;

import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实模型连通性验证（需要网络与 AGNES_API_KEY 环境变量，未设置时自动跳过）。
 *
 * <p>验证点：base-url 不带 /v1 能被 Spring AI 正确拼成 /v1/chat/completions；
 * 并通过 ReactAgent（与生产同一条链路）确认真实工具调用可被触发并执行。</p>
 */
class AgnesModelSmokeTest {

    private static final String BASE_URL = System.getenv().getOrDefault("AGNES_BASE_URL", "https://apihub.agnes-ai.com");
    private static final String MODEL = System.getenv().getOrDefault("AGNES_MODEL", "agnes-3.0-flash");

    private OpenAiChatModel buildModel() {
        String apiKey = System.getenv("AGNES_API_KEY");
        Assumptions.assumeTrue(apiKey != null && !apiKey.isBlank(), "未设置 AGNES_API_KEY，跳过真实调用");

        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(BASE_URL)
                .apiKey(apiKey)
                .restClientBuilder(RestClient.builder())
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model(MODEL).maxTokens(256).build())
                .build();
    }

    @Test
    @DisplayName("真实调用：文本回复 + 用量返回")
    void plainChat() {
        OpenAiChatModel model = buildModel();
        ChatResponse response = model.call(new Prompt(List.of(new UserMessage("只回复两个字：通了"))));

        assertNotNull(response);
        assertNotNull(response.getResult());
        String text = response.getResult().getOutput().getText();
        assertNotNull(text);
        assertTrue(text.contains("通"), "实际返回: " + text);
        assertNotNull(response.getMetadata().getUsage());
        assertTrue(response.getMetadata().getUsage().getTotalTokens() > 0);
    }

    @Test
    @DisplayName("真实调用：ReactAgent 链路下工具能被调用并执行")
    void toolCallingViaReactAgent() throws Exception {
        OpenAiChatModel model = buildModel();
        AtomicBoolean invoked = new AtomicBoolean(false);

        ToolCallback weather = FunctionToolCallback.builder("get_weather",
                        (Map<String, Object> args) -> {
                            invoked.set(true);
                            return "晴，25 度";
                        })
                .description("查询城市天气")
                .inputType(Map.class)
                .inputSchema("{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\",\"description\":\"城市名\"}},\"required\":[\"city\"]}")
                .build();

        ReactAgent agent = ReactAgent.builder()
                .name("smoke_agent")
                .description("连通性冒烟")
                .model(model)
                .systemPrompt("你是简洁的助手，需要信息时必须调用工具。")
                .tools(weather)
                .build();

        AssistantMessage answer = agent.call("北京天气怎么样？请调用工具查询");
        assertNotNull(answer);
        assertTrue(invoked.get(), "工具未被调用，模型返回: " + (answer == null ? "null" : answer.getText()));
    }
}
