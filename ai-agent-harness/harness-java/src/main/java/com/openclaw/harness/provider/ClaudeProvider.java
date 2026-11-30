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
 * Anthropic Claude API Provider（Python 版 harness/provider/claude.py）。
 *
 * <p>手写 HTTP 打到 {@code {baseUrl}/v1/messages}；支持 Extended Thinking。
 * Claude 不支持 role=tool 的独立消息——工具结果需要嵌入 user 消息的 tool_result block。</p>
 */
public class ClaudeProvider implements BaseProvider {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final boolean thinkingEnabled;
    private final int thinkingBudgetTokens;
    private final HttpClient http;

    public ClaudeProvider(String apiKey, String model) {
        this(apiKey, model, null, false, 10000);
    }

    public ClaudeProvider(String apiKey, String model, String baseUrl,
                          boolean thinkingEnabled, int thinkingBudgetTokens) {
        if (apiKey == null || apiKey.isEmpty()) {
            throw new IllegalArgumentException("需要 api_key（Claude Provider）");
        }
        this.apiKey = apiKey;
        this.model = model == null || model.isEmpty() ? "claude-opus-4-5" : model;
        this.baseUrl = baseUrl == null || baseUrl.isEmpty()
                ? "https://api.anthropic.com" : stripTrailingSlash(baseUrl);
        this.thinkingEnabled = thinkingEnabled;
        this.thinkingBudgetTokens = thinkingBudgetTokens;
        this.http = new HttpClient();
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
     * 流式调用：读 Anthropic SSE（event: content_block_delta / message_delta / message_stop），
     * text_delta 回调 onDelta；tool_use 块的 input_json_delta 按 index 拼接。
     */
    @Override
    public LLMResponse completeStream(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                      int maxTokens, double temperature, java.util.function.Consumer<String> onDelta)
            throws Exception {
        String system = "";
        List<Map<String, Object>> filtered = new ArrayList<>();
        if (messages != null) {
            for (Map<String, Object> msg : messages) {
                if ("system".equals(String.valueOf(msg.get("role")))) {
                    system = String.valueOf(msg.getOrDefault("content", ""));
                } else {
                    filtered.add(normalizeMessage(msg));
                }
            }
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("model", model);
        params.put("max_tokens", maxTokens);
        params.put("messages", filtered);
        params.put("temperature", temperature);
        params.put("stream", true);
        if (!system.isEmpty()) {
            params.put("system", system);
        }
        if (tools != null && !tools.isEmpty()) {
            params.put("tools", formatTools(tools));
        }

        Request request = new Request.Builder()
                .url(messagesUrl())
                .post(RequestBody.create(Json.stringify(params), JSON))
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json")
                .build();

        LLMResponse response = new LLMResponse();
        StringBuilder content = new StringBuilder();
        Map<Integer, ToolCall> pendingCalls = new LinkedHashMap<>();
        Map<Integer, StringBuilder> inputFragments = new LinkedHashMap<>();
        Usage usage = null;

        try (okhttp3.Response httpResponse = http.execute(request)) {
            if (!httpResponse.isSuccessful()) {
                String text = httpResponse.body() == null ? "" : httpResponse.body().string();
                throw new IOException("HTTP " + httpResponse.code() + " from " + messagesUrl()
                        + (text.isEmpty() ? "" : " : " + text.substring(0, Math.min(300, text.length()))));
            }
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(httpResponse.body().byteStream(), java.nio.charset.StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                JsonNode event = Json.mapper().readTree(line.substring(5).trim());
                String type = textOr(event.path("type"));
                if ("content_block_start".equals(type)) {
                    if ("tool_use".equals(textOr(event.path("content_block").path("type")))) {
                        int index = event.path("index").asInt(0);
                        pendingCalls.put(index, new ToolCall(
                                textOr(event.path("content_block").path("id")),
                                textOr(event.path("content_block").path("name")),
                                new LinkedHashMap<>()));
                    }
                } else if ("content_block_delta".equals(type)) {
                    JsonNode delta = event.path("delta");
                    String deltaType = textOr(delta.path("type"));
                    if ("text_delta".equals(deltaType)) {
                        String piece = textOr(delta.path("text"));
                        if (!piece.isEmpty()) {
                            content.append(piece);
                            onDelta.accept(piece);
                        }
                    } else if ("input_json_delta".equals(deltaType)) {
                        inputFragments.computeIfAbsent(event.path("index").asInt(0), k -> new StringBuilder())
                                .append(textOr(delta.path("partial_json")));
                    }
                } else if ("message_delta".equals(type)) {
                    JsonNode usageNode = event.path("usage");
                    if (!usageNode.isMissingNode()) {
                        usage = new Usage(usageNode.path("input_tokens").asInt(0),
                                usageNode.path("output_tokens").asInt(0));
                    }
                }
            }
        }

        for (Map.Entry<Integer, ToolCall> entry : pendingCalls.entrySet()) {
            String rawInput = inputFragments.getOrDefault(entry.getKey(), new StringBuilder()).toString();
            if (!rawInput.isEmpty()) {
                try {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> input = Json.mapper().readValue(rawInput, Map.class);
                    entry.getValue().setArgs(input);
                } catch (Exception e) {
                    // 解析失败保持空 args（与 complete() 的容错一致）
                }
            }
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
        // 分离 system prompt
        String system = "";
        List<Map<String, Object>> filtered = new ArrayList<>();
        if (messages != null) {
            for (Map<String, Object> msg : messages) {
                if ("system".equals(String.valueOf(msg.get("role")))) {
                    system = String.valueOf(msg.getOrDefault("content", ""));
                } else {
                    filtered.add(normalizeMessage(msg));
                }
            }
        }

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("model", model);
        params.put("max_tokens", maxTokens);
        params.put("messages", filtered);
        params.put("temperature", temperature);
        if (!system.isEmpty()) {
            params.put("system", system);
        }
        if (tools != null && !tools.isEmpty()) {
            params.put("tools", formatTools(tools));
        }
        if (thinkingEnabled) {
            Map<String, Object> thinking = new LinkedHashMap<>();
            thinking.put("type", "enabled");
            thinking.put("budget_tokens", thinkingBudgetTokens);
            params.put("thinking", thinking);
        }

        JsonNode root = http.postJson(messagesUrl(), params,
                "x-api-key", apiKey,
                "anthropic-version", "2023-06-01",
                "Content-Type", "application/json");
        return parseResponse(root);
    }

    private Map<String, Object> normalizeMessage(Map<String, Object> msg) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("role", msg.get("role"));
        normalized.put("content", msg.get("content"));
        return normalized;
    }

    private List<Map<String, Object>> formatTools(List<Map<String, Object>> tools) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> tool : tools) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", tool.get("name"));
            entry.put("description", tool.getOrDefault("description", ""));
            entry.put("input_schema", tool.getOrDefault("parameters",
                    new LinkedHashMap<String, Object>() {{ put("type", "object"); }}));
            result.add(entry);
        }
        return result;
    }

    private LLMResponse parseResponse(JsonNode root) {
        LLMResponse response = new LLMResponse();
        StringBuilder content = new StringBuilder();
        StringBuilder thinking = new StringBuilder();

        JsonNode contentNode = root.path("content");
        if (contentNode.isArray()) {
            for (JsonNode block : contentNode) {
                String type = textOr(block.path("type"));
                if ("thinking".equals(type)) {
                    thinking.append(textOr(block.path("thinking")));
                } else if ("text".equals(type)) {
                    content.append(textOr(block.path("text")));
                } else if ("tool_use".equals(type)) {
                    Map<String, Object> args = new LinkedHashMap<>();
                    JsonNode input = block.path("input");
                    if (input.isObject()) {
                        args = Json.mapper().convertValue(input, Map.class);
                    }
                    response.addToolCall(new ToolCall(
                            textOr(block.path("id")),
                            textOr(block.path("name")),
                            args));
                }
            }
        }

        // thinking 内容前缀（与 Python 版一致）
        if (thinking.length() > 0) {
            response.setContent("[慢思考过程]\n" + thinking + "\n\n[最终回答]\n" + content);
        } else {
            response.setContent(content.toString());
        }

        JsonNode usageNode = root.path("usage");
        if (!usageNode.isMissingNode()) {
            Usage usage = new Usage();
            usage.setInputTokens(usageNode.path("input_tokens").asInt(0));
            usage.setOutputTokens(usageNode.path("output_tokens").asInt(0));
            response.setUsage(usage);
        }
        response.setStopReason(textOr(root.path("stop_reason")));
        response.setRaw(Json.mapper().convertValue(root, Map.class));
        return response;
    }

    @Override
    public Map<String, Object> formatToolResult(String toolCallId, String content) {
        // Claude 工具结果格式：user 消息中的 tool_result block
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("type", "tool_result");
        block.put("tool_use_id", toolCallId);
        block.put("content", content == null ? "" : content);
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("content", new ArrayList<>(java.util.Collections.singletonList(block)));
        return message;
    }

    @Override
    public Map<String, Object> toAssistantMessage(LLMResponse response) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (response.getContent() != null && !response.getContent().isEmpty()) {
            Map<String, Object> text = new LinkedHashMap<>();
            text.put("type", "text");
            text.put("text", response.getContent());
            blocks.add(text);
        }
        for (ToolCall call : response.getToolCalls()) {
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("type", "tool_use");
            block.put("id", call.getId());
            block.put("name", call.getName());
            block.put("input", call.getArgs());
            blocks.add(block);
        }
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", blocks);
        return message;
    }

    @Override
    public boolean supportsThinking() {
        return true;
    }

    private String messagesUrl() {
        return baseUrl + "/v1/messages";
    }

    private static String stripTrailingSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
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
}
