package com.multiagent.v2.config.cost;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模型价格表（agent.pricing.*），用于把 token 用量折算成金额。
 *
 * <p>单价单位：每 1K token 的金额，币种见 {@link #currency}。
 * 未命中的模型回退 {@link #defaultPrice}。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "agent.pricing")
public class ModelPriceProperties {

    private String currency = "USD";

    private Price defaultPrice = new Price();

    /** key = 模型名前缀（小写匹配），便于覆盖带版本后缀的同族模型 */
    private Map<String, Price> models = new LinkedHashMap<>();

    @Data
    public static class Price {
        private double inputPerK = 0.0;
        private double outputPerK = 0.0;
    }

    /**
     * 按模型名匹配单价：先精确匹配，再按前缀（最长优先）匹配，最后回落默认。
     */
    public Price resolve(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return defaultPrice;
        }
        String key = modelName.toLowerCase();
        Price exact = models.get(key);
        if (exact != null) {
            return exact;
        }
        String bestKey = null;
        for (String candidate : models.keySet()) {
            if (candidate == null || candidate.isBlank()) {
                continue;
            }
            String c = candidate.toLowerCase();
            if (key.startsWith(c) && (bestKey == null || c.length() > bestKey.length())) {
                bestKey = c;
            }
        }
        return bestKey != null ? models.get(bestKey) : defaultPrice;
    }

    /**
     * 计算金额（单位：微元 ×10000，避免浮点累加误差；调用方按 microUsd 存整型）。
     */
    public long costMicros(String modelName, int promptTokens, int completionTokens) {
        Price price = resolve(modelName);
        double cost = promptTokens / 1000.0 * price.getInputPerK()
                + completionTokens / 1000.0 * price.getOutputPerK();
        return Math.round(cost * 1_000_000d);
    }
}
