package com.openclaw.harness.compactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.provider.LLMResponse;
import org.junit.jupiter.api.Test;

/** ContextCompactor：阶梯降级（system 保留 + 远端摘要 + 最近 N 轮）。 */
class ContextCompactorTest {

    /** 摘要 Provider：返回固定摘要。 */
    private static class SummaryProvider implements BaseProvider {
        @Override
        public String model() {
            return "summary";
        }

        @Override
        public LLMResponse complete(List<Map<String, Object>> messages, List<Map<String, Object>> tools,
                                    int maxTokens, double temperature) {
            LLMResponse response = new LLMResponse();
            response.setContent("[摘要] 早期对话已被压缩");
            return response;
        }

        @Override
        public Map<String, Object> formatToolResult(String toolCallId, String content) {
            return new LinkedHashMap<>();
        }

        @Override
        public Map<String, Object> toAssistantMessage(LLMResponse response) {
            return new LinkedHashMap<>();
        }
    }

    @Test
    void estimateSplitsSystemAndBody() {
        ContextCompactor compactor = new ContextCompactor();
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(system(rep("s", 4000)));
        messages.add(user(rep("u", 4000)));
        Map<String, Object> estimate = compactor.estimate(messages);
        // estimateTokens = 字符数 / 4：4000 字符 → 1000
        assertEquals(1000, estimate.get("system"));
        assertEquals(1000, estimate.get("messages"));
    }

    @Test
    void compactKeepsSystemAndRecentTurns() {
        // 阈值 0.01：任何消息都触发压缩
        ContextCompactor compactor = new ContextCompactor(128000, 32000, 4000, 0.75, 0.01, 6);
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(system("system prompt"));
        for (int i = 0; i < 20; i++) {
            messages.add(user("消息 " + i + " " + rep("x", 200)));
        }
        List<Map<String, Object>> compacted = compactor.compact(messages, new SummaryProvider());
        // system + 摘要 + 最近 12 条（preserveLastN*2）
        assertEquals(14, compacted.size());
        assertTrue(String.valueOf(compacted.get(0).get("content")).contains("早期对话已被压缩"));
        assertTrue(String.valueOf(compacted.get(1).get("content")).contains("system prompt"));
    }

    @Test
    void noCompactionUnderThreshold() {
        ContextCompactor compactor = new ContextCompactor();
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(system("short"));
        messages.add(user("short"));
        // 用量比远低于 0.85 → 原样返回
        assertTrue(compactor.compact(messages, new SummaryProvider()) == messages
                || compactor.compact(messages, new SummaryProvider()).size() >= messages.size());
    }

    private static String rep(String s, int n) {
        StringBuilder sb = new StringBuilder(s.length() * n);
        for (int i = 0; i < n; i++) {
            sb.append(s);
        }
        return sb.toString();
    }

    private Map<String, Object> system(String content) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "system");
        msg.put("content", content);
        return msg;
    }

    private Map<String, Object> user(String content) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "user");
        msg.put("content", content);
        return msg;
    }
}
