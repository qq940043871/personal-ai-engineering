package com.openclaw.harness.provider;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.openclaw.harness.util.Json;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * OpenAI 兼容 API Provider（Python 版 harness/provider/openai_compat.py）。
 *
 * <p>支持：OpenAI、豆包（ByteDance）、Qwen（阿里云）、DeepSeek、讯飞星火 MaaS、
 * 火山引擎 Coding Plan 等所有 OpenAI 兼容端点。全部走手写 OkHttp 薄客户端。</p>
 */
public class OpenAiCompatProvider implements BaseProvider {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final HttpClient http;

    public OpenAiCompatProvider(String apiKey, String model, String baseUrl) {
        this(apiKey, model, baseUrl, new HttpClient());
    }

    public OpenAiCompatProvider(String apiKey, String model, String baseUrl, HttpClient http) {
        if (apiKey == null || apiKey.isEmpty()) {
            throw new IllegalArgumentException("需要 api_key（OpenAI 兼容 Provider）");
        }
        this.apiKey = apiKey;
        this.model = model;
        this.baseUrl = baseUrl == null || baseUrl.isEmpty()
                ? "https://api.openai.com/v1" : stripTrailingSlash(baseUrl);
        this.http = http;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public boolean supportsStreaming() {
        return true;
    }

    /**
     * 流式调用：OkHttp 读 SSE（data: {...}），每段 content delta 回调 onDelta，
     * tool_calls 按 index 累积分片（arguments 拼接），最后一段带 usage。
     */
    @Override
    public LLMResponse completeStream(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                      int maxTokens, double temperature, java.util.function.Consumer<String> onDelta)
            throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("model", model);
        params.put("max_tokens", maxTokens);
        params.put("temperature", temperature);
        params.put("messages", messages == null ? new ArrayList<>() : messages);
        params.put("stream", true);
        if (tools != null && !tools.isEmpty()) {
            params.put("tools", formatTools(tools));
            params.put("tool_choice", "auto");
        }

        String[] auth = authHeaders();
        Request request = new Request.Builder()
                .url(chatCompletionsUrl())
                .post(RequestBody.create(Json.stringify(params), JSON))
                .header(auth[0], auth[1])
                .header("Content-Type", "application/json")
                .build();

        LLMResponse response = new LLMResponse();
        StringBuilder content = new StringBuilder();
        Map<Integer, StringBuilder> argFragments = new LinkedHashMap<>();
        Map<Integer, ToolCall> pendingCalls = new LinkedHashMap<>();
        Usage usage = null;

        try (okhttp3.Response httpResponse = http.execute(request)) {
            if (!httpResponse.isSuccessful()) {
                String text = httpResponse.body() == null ? "" : httpResponse.body().string();
                throw new IOException("HTTP " + httpResponse.code() + " from " + chatCompletionsUrl()
                        + (text.isEmpty() ? "" : " : " + truncate(text, 300)));
            }
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(httpResponse.body().byteStream(), java.nio.charset.StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                String data = line.substring(5).trim();
                if ("[DONE]".equals(data)) {
                    break;
                }
                JsonNode chunk = Json.mapper().readTree(data);
                JsonNode choices = chunk.path("choices");
                if (choices.isArray() && !choices.isEmpty()) {
                    JsonNode choice = choices.get(0);
                    JsonNode delta = choice.has("delta") ? choice.path("delta")
                            : choice.path("message").path("delta");
                    String piece = textOr(delta.path("content"));
                    if (!piece.isEmpty()) {
                        content.append(piece);
                        onDelta.accept(piece);
                    }
                    JsonNode toolCalls = delta.path("tool_calls");
                    if (toolCalls.isArray()) {
                        for (JsonNode tc : toolCalls) {
                            int index = tc.path("index").asInt(0);
                            ToolCall call = pendingCalls.get(index);
                            if (call == null) {
                                call = new ToolCall(textOr(tc.path("id")), textOr(tc.path("function").path("name")),
                                        new LinkedHashMap<>());
                                pendingCalls.put(index, call);
                            }
                            argFragments.computeIfAbsent(index, k -> new StringBuilder())
                                    .append(textOr(tc.path("function").path("arguments")));
                        }
                    }
                }
                JsonNode usageNode = chunk.path("usage");
                if (!usageNode.isMissingNode()) {
                    usage = new Usage(usageNode.path("prompt_tokens").asInt(0),
                            usageNode.path("completion_tokens").asInt(0));
                }
            }
        }

        for (Map.Entry<Integer, ToolCall> entry : pendingCalls.entrySet()) {
            String rawArgs = argFragments.getOrDefault(entry.getKey(), new StringBuilder()).toString();
            entry.getValue().setArgs(parseArguments(rawArgs));
            response.addToolCall(entry.getValue());
        }
        response.setContent(content.toString());
        if (usage != null) {
            response.setUsage(usage);
        }
        return response;
    }

    @Override
    public LLMResponse complete(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                 int maxTokens, double temperature) throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("model", model);
        params.put("max_tokens", maxTokens);
        params.put("temperature", temperature);
        params.put("messages", messages == null ? new ArrayList<>() : messages);

        if (tools != null && !tools.isEmpty()) {
            params.put("tools", formatTools(tools));
            params.put("tool_choice", "auto");
        }

        String[] auth = authHeaders();
        JsonNode root = http.postJson(chatCompletionsUrl(), params,
                auth[0], auth[1],
                "Content-Type", "application/json");
        return parseResponse(root);
    }

    /** 豆包（ByteDance）Provider - 预配置 */
    public static OpenAiCompatProvider doubao(String apiKey, String model) {
        return new OpenAiCompatProvider(apiKey, modelOrDefault(model, "doubao-pro-32k"),
                "https://ark.cn-beijing.volces.com/api/v3");
    }

    /** 通义千问（阿里云）Provider - 预配置 */
    public static OpenAiCompatProvider qwen(String apiKey, String model) {
        return new OpenAiCompatProvider(apiKey, modelOrDefault(model, "qwen-max"),
                "https://dashscope.aliyuncs.com/compatible-mode/v1");
    }

    /** DeepSeek Provider - 预配置 */
    public static OpenAiCompatProvider deepseek(String apiKey, String model) {
        return new OpenAiCompatProvider(apiKey, modelOrDefault(model, "deepseek-chat"),
                "https://api.deepseek.com");
    }

    /** 讯飞星火 MaaS Provider - 预配置（OpenAI 兼容协议；思考内容在 reasoning_content 字段） */
    public static OpenAiCompatProvider spark(String apiKey, String model, String baseUrl) {
        return new OpenAiCompatProvider(apiKey, modelOrDefault(model, "spark-x2.6"),
                baseUrl == null || baseUrl.isEmpty()
                        ? "https://maas-api.cn-huabei-1.xf-yun.com/v2" : baseUrl);
    }

    /**
     * 火山引擎 Coding Plan Provider - 预配置。
     *
     * <p>API Key 必须以 {@code ark-} 开头；使用 Bearer Token 认证打到
     * {@code /api/coding/v3} 端点。</p>
     */
    public static OpenAiCompatProvider volcenginePlan(String apiKey, String model) {
        if (apiKey == null || !apiKey.startsWith("ark-")) {
            throw new IllegalArgumentException("火山引擎 Coding Plan API Key 必须以 'ark-' 开头");
        }
        HttpClient http = new HttpClient();
        OpenAiCompatProvider provider = new OpenAiCompatProvider(apiKey,
                modelOrDefault(model, "ark-code-latest"), "https://ark.cn-beijing.volces.com/api/coding/v3");
        // 覆写客户端认证头：通过额外 Header 实现（OkHttp 每次请求都带）
        provider.httpWithBearer(apiKey);
        return provider;
    }

    /** 允许工厂以 Bearer Token 覆写认证（火山引擎 Coding Plan 用）。 */
    void httpWithBearer(String bearer) {
        this.bearerToken = bearer;
    }

    private String bearerToken;

    /** 认证头：默认 Bearer apiKey；被覆写后（火山引擎 Coding Plan）用 Bearer token。 */
    private String[] authHeaders() {
        if (bearerToken != null) {
            return new String[]{"Authorization", "Bearer " + bearerToken};
        }
        return new String[]{"Authorization", "Bearer " + apiKey};
    }

    private String chatCompletionsUrl() {
        return baseUrl + "/chat/completions";
    }

    private List<Map<String, Object>> formatTools(List<Map<String, Object>> tools) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> tool : tools) {
            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", String.valueOf(tool.get("name")));
            function.put("description", String.valueOf(tool.getOrDefault("description", "")));
            function.put("parameters", tool.getOrDefault("parameters",
                    new LinkedHashMap<String, Object>() {{ put("type", "object"); }}));
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("type", "function");
            entry.put("function", function);
            result.add(entry);
        }
        return result;
    }

    private LLMResponse parseResponse(JsonNode root) throws IOException {
        JsonNode choices = root.path("choices");
        if (choices.isMissingNode() || choices.size() == 0) {
            throw new IOException("LLM 响应缺少 choices: " + truncate(Json.stringify(root), 300));
        }
        JsonNode message = choices.get(0).path("message");

        LLMResponse response = new LLMResponse();
        response.setContent(textOr(message.path("content")));

        // 推理模型（spark-x2.6 / deepseek-r1 等）把思考放在 reasoning_content，
        // 思考耗尽 max_tokens 时 content 为空，兜底避免 Agent 静默无输出
        if (response.getContent().isEmpty()) {
            String reasoning = textOr(message.path("reasoning_content"));
            if (!reasoning.isEmpty()) {
                response.setContent(reasoning);
            }
        }

        JsonNode toolCalls = message.path("tool_calls");
        if (toolCalls.isArray()) {
            for (JsonNode call : toolCalls) {
                String id = textOr(call.path("id"));
                JsonNode function = call.path("function");
                String name = textOr(function.path("name"));
                Map<String, Object> args = parseArguments(textOr(function.path("arguments")));
                response.addToolCall(new ToolCall(id, name, args));
            }
        }

        JsonNode usageNode = root.path("usage");
        if (!usageNode.isMissingNode()) {
            Usage usage = new Usage();
            usage.setInputTokens(usageNode.path("prompt_tokens").asInt(0));
            usage.setOutputTokens(usageNode.path("completion_tokens").asInt(0));
            response.setUsage(usage);
        }

        response.setStopReason(textOr(choices.get(0).path("finish_reason")));
        response.setRaw(Json.mapper().convertValue(root, Map.class));
        return response;
    }

    private static Map<String, Object> parseArguments(String raw) {
        if (raw == null || raw.isEmpty()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = Json.mapper()
                    .readValue(raw, Map.class);
            return parsed == null ? new LinkedHashMap<>() : parsed;
        } catch (Exception e) {
            // Python 版：JSONDecodeError → args = {}
            return new LinkedHashMap<>();
        }
    }

    @Override
    public Map<String, Object> formatToolResult(String toolCallId, String content) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("role", "tool");
        result.put("tool_call_id", toolCallId);
        result.put("content", content == null ? "" : content);
        return result;
    }

    @Override
    public Map<String, Object> toAssistantMessage(LLMResponse response) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", response.getContent());
        if (response.hasToolCalls()) {
            List<Map<String, Object>> toolCalls = new ArrayList<>();
            for (ToolCall call : response.getToolCalls()) {
                Map<String, Object> function = new LinkedHashMap<>();
                function.put("name", call.getName());
                // ensure_ascii=False 口径
                function.put("arguments", Json.stringify(call.getArgs()));
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", call.getId());
                entry.put("type", "function");
                entry.put("function", function);
                toolCalls.add(entry);
            }
            message.put("tool_calls", toolCalls);
        }
        return message;
    }

    private static String stripTrailingSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static String modelOrDefault(String model, String fallback) {
        return model == null || model.isEmpty() ? fallback : model;
    }

    private static String textOr(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return "";
        }
        if (node.isTextual()) {
            return node.asText();
        }
        return node.toString();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
