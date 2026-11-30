package com.openclaw.harness.loop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import com.openclaw.harness.middleware.MiddlewareChain;
import com.openclaw.harness.middleware.ShellGuardMiddleware;
import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.provider.LLMResponse;
import com.openclaw.harness.provider.ToolCall;
import com.openclaw.harness.provider.Usage;
import com.openclaw.harness.session.SessionManager;
import com.openclaw.harness.tools.ToolRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Main Loop：Think → Act → Observe 全流程（用脚本 Provider 模拟 LLM）。 */
class MainLoopTest {

    /** 脚本 Provider：第一轮返回工具调用，第二轮返回最终文本。 */
    private static class ScriptedProvider implements BaseProvider {
        final AtomicInteger calls = new AtomicInteger();
        final List<List<Map<String, Object>>> receivedMessages = new ArrayList<>();

        @Override
        public String model() {
            return "scripted";
        }

        @Override
        public LLMResponse complete(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                    int maxTokens, double temperature) {
            receivedMessages.add(new ArrayList<>(messages));
            LLMResponse response = new LLMResponse();
            if (calls.getAndIncrement() == 0) {
                ToolCall call = new ToolCall("call_1", "noop", new HashMap<String, Object>());
                response.addToolCall(call);
            } else {
                response.setContent("任务完成");
                Usage usage = new Usage(10, 5);
                response.setUsage(usage);
            }
            return response;
        }

        @Override
        public Map<String, Object> formatToolResult(String toolCallId, String content) {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("role", "tool");
            msg.put("tool_call_id", toolCallId);
            msg.put("content", content);
            return msg;
        }

        @Override
        public Map<String, Object> toAssistantMessage(LLMResponse response) {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("role", "assistant");
            msg.put("content", response.getContent());
            if (response.hasToolCalls()) {
                List<Map<String, Object>> toolCalls = new ArrayList<>();
                for (ToolCall call : response.getToolCalls()) {
                    Map<String, Object> function = new LinkedHashMap<>();
                    function.put("name", call.getName());
                    function.put("arguments", "{}");
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("id", call.getId());
                    entry.put("type", "function");
                    entry.put("function", function);
                    toolCalls.add(entry);
                }
                msg.put("tool_calls", toolCalls);
            }
            return msg;
        }
    }

    /** 支持流式的 Provider：completeStream 走 complete 后把 content 分段推 delta。 */
    private static class StreamingProvider extends ScriptedProvider {
        @Override
        public boolean supportsStreaming() {
            return true;
        }

        @Override
        public LLMResponse complete(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                    int maxTokens, double temperature) {
            LLMResponse response = super.complete(messages, tools, maxTokens, temperature);
            if (response.getContent() != null) {
                response.setContent("流式输出拼接"); // 换成可识别的流式标记
            }
            return response;
        }

        @Override
        public LLMResponse completeStream(List<Map<String, Object>> messages,
                                          List<Map<String, Object>> tools,
                                          int maxTokens, double temperature,
                                          Consumer<String> onDelta) {
            LLMResponse response = complete(messages, tools, maxTokens, temperature);
            String content = response.getContent() == null ? "" : response.getContent();
            if (content.length() > 2) {
                onDelta.accept(content.substring(0, 2));
                onDelta.accept(content.substring(2));
            } else if (!content.isEmpty()) {
                onDelta.accept(content);
            }
            return response;
        }
    }

    /** 返回危险 run_command 调用的 Provider（中间件拦截测试用）：首轮调用命令，之后收尾。 */
    private static class ShellCommandProvider implements BaseProvider {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public String model() {
            return "scripted";
        }

        @Override
        public LLMResponse complete(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                    int maxTokens, double temperature) {
            LLMResponse response = new LLMResponse();
            if (calls.getAndIncrement() == 0) {
                Map<String, Object> args = new LinkedHashMap<>();
                args.put("command", "rm -rf /");
                response.addToolCall(new ToolCall("call_1", "run_command", args));
            } else {
                response.setContent("任务完成");
            }
            return response;
        }

        @Override
        public Map<String, Object> formatToolResult(String toolCallId, String content) {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("role", "tool");
            msg.put("tool_call_id", toolCallId);
            msg.put("content", content);
            return msg;
        }

        @Override
        public Map<String, Object> toAssistantMessage(LLMResponse response) {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("role", "assistant");
            msg.put("content", response.getContent());
            if (response.hasToolCalls()) {
                List<Map<String, Object>> toolCalls = new ArrayList<>();
                for (ToolCall call : response.getToolCalls()) {
                    Map<String, Object> function = new LinkedHashMap<>();
                    function.put("name", call.getName());
                    function.put("arguments", "{}");
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("id", call.getId());
                    entry.put("type", "function");
                    entry.put("function", function);
                    toolCalls.add(entry);
                }
                msg.put("tool_calls", toolCalls);
            }
            return msg;
        }
    }

    private ToolRegistry registry;
    private ScriptedProvider provider;

    @BeforeEach
    void setUp() {
        registry = new ToolRegistry();
        registry.register("noop", "空操作",
                new HashMap<String, Object>(),
                args -> "noop-result");
        provider = new ScriptedProvider();
    }

    @Test
    void runsThinkActObserveLoop() {
        MainLoop loop = new MainLoop(provider, registry, "你是测试Agent", 5, 1024, null, null, null, null, null);
        LoopResult result = loop.run("做个任务");

        assertTrue(result.isSuccess());
        assertEquals("任务完成", result.getContent());
        assertEquals(LoopStatus.COMPLETED, result.getStatus());
        assertEquals(2, provider.calls.get());
        assertEquals(1, result.getStats().getToolCalls());
        assertEquals(15, result.getStats().getTotalTokens());
        assertEquals(4, provider.receivedMessages.get(1).size()); // system + user + assistant + tool 结果
    }

    @Test
    void stopsWhenNoToolCalls() {
        provider.calls.set(1); // 直接进入第二轮（无工具调用）
        MainLoop loop = new MainLoop(provider, registry, "", 5, 1024, null, null, null, null, null);
        LoopResult result = loop.run("直接回答");
        assertTrue(result.isSuccess());
        assertEquals(1, result.getStats().getTurns());
    }

    @Test
    void tokenBudgetTerminates() {
        MainLoop loop = new MainLoop(provider, registry, "", 5, 1024, 5L, null, null, null, null);
        LoopResult result = loop.run("任务");
        assertEquals(LoopStatus.MAX_TURNS_REACHED, result.getStatus());
        assertTrue(result.getContent().contains("Token 预算超限"));
    }

    @Test
    void eventsAreEmitted() {
        List<String> events = new ArrayList<>();
        MainLoop loop = new MainLoop(provider, registry, "", 5, 1024, null, null, null, null, null);
        loop.on("turn_start", args -> events.add("turn_start"));
        loop.on("tool_call", args -> events.add("tool_call"));
        loop.on("tool_result", args -> events.add("tool_result"));
        loop.run("任务");
        assertTrue(events.contains("turn_start"));
        assertTrue(events.contains("tool_call"));
        assertTrue(events.contains("tool_result"));
    }

    @Test
    void middlewareBlocksDangerousTool() {
        ToolRegistry shellTools = new ToolRegistry();
        shellTools.register("run_command", "执行命令",
                new HashMap<String, Object>(),
                args -> "executed");
        MiddlewareChain chain = new MiddlewareChain().add(new ShellGuardMiddleware());

        List<String> toolResults = new ArrayList<>();
        MainLoop loop = new MainLoop(new ShellCommandProvider(), shellTools, "", 5, 1024, null,
                t -> toolResults.addAll(extractContents(t.getToolResults())),
                null, null, null)
                .withMiddleware(chain);

        LoopResult result = loop.run("删掉 / 目录");
        assertEquals(1, result.getStats().getToolCalls());
        assertEquals(1, toolResults.size());
        assertTrue(toolResults.get(0).contains("安全策略拦截"), toolResults.get(0));
        assertTrue(toolResults.get(0).contains("rm"), toolResults.get(0));
    }

    @Test
    void streamsTokenDeltasWhenSupported() {
        StreamingProvider streaming = new StreamingProvider();
        MainLoop loop = new MainLoop(streaming, registry, "", 5, 1024, null, null, null, null, null);
        List<String> deltas = new ArrayList<>();
        loop.on("token_delta", args -> deltas.add(String.valueOf(((Map<?, ?>) args[0]).get("delta"))));
        LoopResult result = loop.run("流式任务");
        assertTrue(result.isSuccess());
        assertFalse(deltas.isEmpty());
        assertEquals("流式输出拼接", result.getContent());
    }

    @Test
    void checkpointPersistsPerTurn() throws Exception {
        Path dir = Files.createTempDirectory("checkpoint-test");
        SessionManager manager = new SessionManager(dir);
        SessionManager.Session session = manager.create("任务");
        MainLoop loop = new MainLoop(provider, registry, "", 5, 1024, null, null, null, null, null)
                .withCheckpoint(session, true);
        loop.run("写点东西");
        List<Map<String, Object>> checkpoint = session.loadCheckpoint();
        assertTrue(checkpoint != null && !checkpoint.isEmpty());
        // systemPrompt 为空 → user + assistant + tool = 3 条
        assertEquals(3, checkpoint.size());
    }

    @Test
    void statefulLoopKeepsHistory() {
        StatefulMainLoop loop = new StatefulMainLoop(provider, registry, "", 5, 1024, null, null, null, null, null);
        loop.run("第一轮");
        assertFalse(loop.getPersistentMessages().isEmpty());
        int afterFirst = loop.getPersistentMessages().size();
        provider.calls.set(1);
        loop.run("第二轮");
        assertTrue(loop.getPersistentMessages().size() > afterFirst);
    }

    /** 从工具结果消息里抽出 content 列表（中间件拦截测试用）。 */
    private static List<String> extractContents(List<Map<String, Object>> toolResults) {
        List<String> contents = new ArrayList<>();
        for (Map<String, Object> r : toolResults) {
            contents.add(String.valueOf(r.get("content")));
        }
        return contents;
    }
}
