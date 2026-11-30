package com.openclaw.harness.compactor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.openclaw.harness.provider.BaseProvider;

/**
 * Context Compaction（Python 版 harness/context_compactor.py 的核心子集）。
 *
 * <p>阶梯降级策略：按 Token 预算动态压缩对话上下文——
 * 1. 保留 System Prompt（最高优先级，永不压缩）
 * 2. 保留最近 N 轮
 * 3. 中间消息截断/摘要
 * 4. 早期消息丢弃</p>
 */
public class ContextCompactor {

    public enum Strategy {
        NONE,       // 不压缩
        TRUNCATE,   // 直接截断
        SUMMARY,    // 生成摘要
        MIXED       // 最近保留 + 远端摘要
    }

    private final int maxTotalTokens;
    private final int reservedTokens;
    private final int minContextTokens;
    private final double warningThreshold;
    private final double compactionThreshold;
    private final int preserveLastN;

    public ContextCompactor() {
        this(128000, 32000, 4000, 0.75, 0.85, 6);
    }

    public ContextCompactor(int maxTotalTokens, int reservedTokens, int minContextTokens,
                            double warningThreshold, double compactionThreshold,
                            int preserveLastN) {
        this.maxTotalTokens = maxTotalTokens;
        this.reservedTokens = reservedTokens;
        this.minContextTokens = minContextTokens;
        this.warningThreshold = warningThreshold;
        this.compactionThreshold = compactionThreshold;
        this.preserveLastN = preserveLastN;
    }

    /** 触发压缩的用量比阈值（主循环 Think 前检查）。 */
    public double compactionThreshold() {
        return compactionThreshold;
    }

    /** 缺省 Token 估算：字符数 / 4。 */
    public static int estimateTokens(String text) {
        return text == null ? 0 : text.length() / 4;
    }

    /** 估算整段消息历史的 Token 分布。 */
    public Map<String, Object> estimate(List<Map<String, Object>> messages) {
        int system = 0;
        int body = 0;
        for (Map<String, Object> msg : messages) {
            String content = String.valueOf(msg.getOrDefault("content", ""));
            if ("system".equals(msg.get("role"))) {
                system += estimateTokens(content);
            } else {
                body += estimateTokens(content);
            }
        }
        int available = maxTotalTokens - reservedTokens;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", system + body);
        result.put("system", system);
        result.put("messages", body);
        result.put("available", available);
        result.put("usage_ratio", available == 0 ? 0.0 : (double) (system + body) / available);
        return result;
    }

    /**
     * 压缩消息历史。
     *
     * @param messages 原始消息
     * @param summaryProvider 摘要模型（SUMMARY/MIXED 策略需要，可为 null → 退化为 TRUNCATE）
     * @return 压缩后的消息列表
     */
    public List<Map<String, Object>> compact(List<Map<String, Object>> messages,
                                              BaseProvider summaryProvider) {
        Map<String, Object> estimate = estimate(messages);
        double ratio = (Double) estimate.get("usage_ratio");
        if (ratio <= compactionThreshold) {
            return messages; // 未达阈值，不压缩
        }

        // 分离 system 与其余消息
        List<Map<String, Object>> systemMessages = new ArrayList<>();
        List<Map<String, Object>> bodyMessages = new ArrayList<>();
        for (Map<String, Object> msg : messages) {
            if ("system".equals(msg.get("role"))) {
                systemMessages.add(msg);
            } else {
                bodyMessages.add(msg);
            }
        }

        int keepFrom = Math.max(0, bodyMessages.size() - preserveLastN * 2);
        List<Map<String, Object>> recent = new ArrayList<>(
                bodyMessages.subList(keepFrom, bodyMessages.size()));
        List<Map<String, Object>> older = new ArrayList<>(bodyMessages.subList(0, keepFrom));

        if (older.isEmpty() || summaryProvider == null) {
            // TRUNCATE：只保留 system + 最近 N 轮
            List<Map<String, Object>> result = new ArrayList<>(systemMessages);
            result.addAll(recent);
            return result;
        }

        // SUMMARY/MIXED：早期消息交给小模型摘要（摘要请求失败则退化为截断）
        String summary;
        try {
            summary = summarize(older, summaryProvider);
        } catch (Exception e) {
            List<Map<String, Object>> result = new ArrayList<>(systemMessages);
            result.addAll(recent);
            return result;
        }
        Map<String, Object> summaryMessage = new LinkedHashMap<>();
        summaryMessage.put("role", "system");
        summaryMessage.put("content", "[早前对话摘要] " + summary);
        List<Map<String, Object>> result = new ArrayList<>();
        result.add(summaryMessage);
        result.addAll(systemMessages);
        result.addAll(recent);
        return result;
    }

    /** 调用摘要模型生成早期对话摘要。 */
    protected String summarize(List<Map<String, Object>> older, BaseProvider provider) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> msg : older) {
            sb.append("[").append(msg.get("role")).append("] ")
                    .append(String.valueOf(msg.get("content"))).append("\n");
        }
        List<Map<String, Object>> summaryMessages = new ArrayList<>();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("role", "user");
        user.put("content", "简明摘要，保留关键信息：\n" + sb);
        summaryMessages.add(user);

        com.openclaw.harness.provider.LLMResponse response =
                provider.complete(summaryMessages, null, 1024, 0.0);
        return response.getContent() == null ? "" : response.getContent().trim();
    }
}
