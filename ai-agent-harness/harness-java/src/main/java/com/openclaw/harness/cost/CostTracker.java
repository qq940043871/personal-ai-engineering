package com.openclaw.harness.cost;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Cost Tracker（Python 版 harness/cost_tracker.py 的核心子集）。
 *
 * <p>实时追踪 Token 使用、按模型单价计算成本；单价表为每 1M tokens 的美元价。</p>
 */
public class CostTracker {

    /** 模型定价（每 1M Tokens）：model → [inputPrice, outputPrice] */
    private static final Map<String, double[]> PRICING = new HashMap<>();

    static {
        // 当前仅使用 agnes-3.0-flash；单价（每 1M tokens，美元）按官方定价填，
        // 未填时 recordUsage 按默认价 3.0 / 15.0 估算
        // PRICING.put("agnes-3.0-flash", new double[]{inputPrice, outputPrice});
    }

    private double totalCost;
    private final Map<String, UsageRecord> byModel = new LinkedHashMap<>();

    /** 记录一次模型使用。 */
    public void recordUsage(String model, int promptTokens, int completionTokens) {
        double[] price = PRICING.get(model);
        double inputPrice = price != null ? price[0] : 3.0;
        double outputPrice = price != null ? price[1] : 15.0;
        double cost = (promptTokens * inputPrice + completionTokens * outputPrice) / 1_000_000.0;
        totalCost += cost;

        UsageRecord record = byModel.computeIfAbsent(model == null ? "unknown" : model,
                k -> new UsageRecord(k));
        record.inputTokens += promptTokens;
        record.outputTokens += completionTokens;
        record.cost += cost;
    }

    public double getTotalCost() {
        return totalCost;
    }

    public Map<String, UsageRecord> getByModel() {
        return byModel;
    }

    /** 成本报告（与 Python 版 report 口径一致）。 */
    public Map<String, Object> report() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total_cost", Math.round(totalCost * 1_000_000.0) / 1_000_000.0);
        result.put("by_model", byModel);
        return result;
    }

    /** 单模型累计用量。 */
    public static class UsageRecord {
        private final String model;
        private int inputTokens;
        private int outputTokens;
        private double cost;

        UsageRecord(String model) {
            this.model = model;
        }

        public String getModel() {
            return model;
        }

        public int getInputTokens() {
            return inputTokens;
        }

        public int getOutputTokens() {
            return outputTokens;
        }

        public int getTotalTokens() {
            return inputTokens + outputTokens;
        }

        public double getCost() {
            return Math.round(cost * 1_000_000.0) / 1_000_000.0;
        }

        @Override
        public String toString() {
            return model + ": " + getTotalTokens() + " tokens, $" + getCost();
        }
    }
}
