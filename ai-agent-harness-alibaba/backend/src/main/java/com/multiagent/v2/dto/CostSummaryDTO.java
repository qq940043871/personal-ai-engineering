package com.multiagent.v2.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 成本汇总视图。
 */
@Data
public class CostSummaryDTO {

    private LocalDateTime from;

    private LocalDateTime to;

    private String currency;

    private long totalTokens;

    /** 估算金额（按价格表折算） */
    private double estimatedCost;

    private Map<String, Bucket> byModel;

    private Map<String, Bucket> byAgent;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Bucket {
        private String key;
        private long tokens;
        private long calls;
        private double cost;

        public Bucket(String key, long tokens, long calls) {
            this.key = key;
            this.tokens = tokens;
            this.calls = calls;
        }
    }

}
