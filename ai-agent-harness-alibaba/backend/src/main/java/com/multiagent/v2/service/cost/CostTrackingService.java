package com.multiagent.v2.service.cost;

import com.multiagent.v2.config.cost.ModelPriceProperties;
import com.multiagent.v2.dto.CostSummaryDTO;
import com.multiagent.v2.entity.ChatMessageEntity;
import com.multiagent.v2.entity.TaskExecutionEntity;
import com.multiagent.v2.repository.ChatMessageRepository;
import com.multiagent.v2.repository.TaskExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 成本核算：按模型单价把 token 用量折成金额，写入消息表（明细）并累加到任务执行表（汇总）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CostTrackingService {

    private final ChatMessageRepository chatMessageRepository;
    private final TaskExecutionRepository taskExecutionRepository;
    private final ModelPriceProperties priceProperties;

    /**
     * 记录一次模型调用的用量。
     *
     * @param estimated 上游未返回 usage 时为 true（按字符数估算）
     */
    public void recordModelCall(String threadId, Long agentId, String agentName, String model,
                                Integer promptTokens, Integer completionTokens,
                                long latencyMs, boolean estimated) {
        int prompt = nvl(promptTokens);
        int completion = nvl(completionTokens);
        if (prompt == 0 && completion == 0) {
            return;
        }
        long costMicros = priceProperties.costMicros(model, prompt, completion);

        try {
            ChatMessageEntity record = new ChatMessageEntity();
            record.setThreadId(threadId == null ? "unknown" : threadId);
            record.setAgentId(agentId == null ? 0L : agentId);
            record.setMessageType(ChatMessageEntity.MessageType.ASSISTANT);
            record.setModelName(model == null ? "unknown" : model);
            record.setTokenCount(prompt + completion);
            record.setLatencyMs(latencyMs);
            // 明细只记用量，不重复存正文
            record.setContent(estimated ? "[usage-estimated]" : null);
            chatMessageRepository.save(record);
        } catch (Exception e) {
            log.warn("[Cost] 写入用量明细失败 threadId={}: {}", threadId, e.getMessage());
        }

        if (threadId != null && !threadId.isBlank()) {
            accumulateToTask(threadId, prompt, completion, costMicros);
        }
    }

    private void accumulateToTask(String threadId, int prompt, int completion, long costMicros) {
        try {
            List<TaskExecutionEntity> records = taskExecutionRepository.findByThreadId(threadId);
            for (TaskExecutionEntity record : records) {
                record.setPromptTokens(nvl(record.getPromptTokens()) + prompt);
                record.setCompletionTokens(nvl(record.getCompletionTokens()) + completion);
                record.setTotalTokens(nvl(record.getTotalTokens()) + prompt + completion);
                record.setModelCalls(nvl(record.getModelCalls()) + 1);
                record.setCostMicros((record.getCostMicros() == null ? 0L : record.getCostMicros()) + costMicros);
                taskExecutionRepository.save(record);
            }
        } catch (Exception e) {
            log.warn("[Cost] 累加任务成本失败 threadId={}: {}", threadId, e.getMessage());
        }
    }

    // ── 查询 ────────────────────────────────────────────────────

    public CostSummaryDTO summary(LocalDateTime from, LocalDateTime to, Long agentId) {
        LocalDateTime start = from != null ? from : LocalDateTime.now().minusDays(7);
        LocalDateTime end = to != null ? to : LocalDateTime.now();

        CostSummaryDTO dto = new CostSummaryDTO();
        dto.setFrom(start);
        dto.setTo(end);
        dto.setCurrency(priceProperties.getCurrency());

        long total = agentId == null
                ? nvl(chatMessageRepository.sumTokensBetween(start, end))
                : nvl(chatMessageRepository.sumTokensByAgentBetween(agentId, start, end));
        dto.setTotalTokens(total);
        dto.setEstimatedCost(estimateCostByModel(start, end));

        Map<String, CostSummaryDTO.Bucket> byModel = new LinkedHashMap<>();
        for (Object[] row : chatMessageRepository.sumTokensGroupByModel(start, end)) {
            String model = row[0] == null ? "unknown" : row[0].toString();
            long tokens = row[1] == null ? 0L : ((Number) row[1]).longValue();
            long calls = row[2] == null ? 0L : ((Number) row[2]).longValue();
            CostSummaryDTO.Bucket bucket = new CostSummaryDTO.Bucket(model, tokens, calls);
            bucket.setCost(priceProperties.costMicros(model, (int) tokens, 0) / 1_000_000d);
            byModel.put(model, bucket);
        }
        dto.setByModel(byModel);

        Map<String, CostSummaryDTO.Bucket> byAgent = new LinkedHashMap<>();
        for (Object[] row : chatMessageRepository.sumTokensGroupByAgent(start, end)) {
            String key = row[0] == null ? "unknown" : row[0].toString();
            long tokens = row[1] == null ? 0L : ((Number) row[1]).longValue();
            long calls = row[2] == null ? 0L : ((Number) row[2]).longValue();
            byAgent.put(key, new CostSummaryDTO.Bucket(key, tokens, calls));
        }
        dto.setByAgent(byAgent);
        return dto;
    }

    private double estimateCostByModel(LocalDateTime from, LocalDateTime to) {
        double cost = 0d;
        for (Object[] row : chatMessageRepository.sumTokensGroupByModel(from, to)) {
            String model = row[0] == null ? "unknown" : row[0].toString();
            long tokens = row[1] == null ? 0L : ((Number) row[1]).longValue();
            cost += priceProperties.costMicros(model, (int) tokens, 0) / 1_000_000d;
        }
        return cost;
    }

    private int nvl(Integer value) {
        return value == null ? 0 : value;
    }

    private long nvl(Long value) {
        return value == null ? 0L : value;
    }
}
