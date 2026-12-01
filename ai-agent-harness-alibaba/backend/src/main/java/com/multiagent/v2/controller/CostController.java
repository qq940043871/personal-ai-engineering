package com.multiagent.v2.controller;

import com.multiagent.v2.common.result.R;
import com.multiagent.v2.dto.CostSummaryDTO;
import com.multiagent.v2.repository.ChatMessageRepository;
import com.multiagent.v2.service.cost.CostTrackingService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * 成本核算查询：按时间区间 / 智能体 / 模型 / 线程汇总 token 与金额。
 */
@RestController
@RequestMapping("/v1/costs")
@RequiredArgsConstructor
public class CostController {

    private final CostTrackingService costTrackingService;
    private final ChatMessageRepository chatMessageRepository;

    @GetMapping("/summary")
    public R<CostSummaryDTO> summary(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(required = false) Long agentId) {
        return R.ok(costTrackingService.summary(from, to, agentId));
    }

    @GetMapping("/thread/{threadId}")
    public R<Long> threadTokens(@PathVariable String threadId) {
        Long tokens = chatMessageRepository.sumTokensByThread(threadId);
        return R.ok(tokens == null ? 0L : tokens);
    }
}
