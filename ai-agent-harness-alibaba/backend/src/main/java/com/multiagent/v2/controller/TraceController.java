package com.multiagent.v2.controller;

import com.multiagent.v2.common.result.R;
import com.multiagent.v2.config.trace.TraceSpan;
import com.multiagent.v2.service.trace.AgentTraceRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 决策链查询：执行结束后用 threadId 复盘「哪一步开始跑偏」。
 */
@RestController
@RequestMapping("/v1/traces")
@RequiredArgsConstructor
public class TraceController {

    private final AgentTraceRecorder traceRecorder;

    /** 结构化节点列表 */
    @GetMapping("/{threadId}")
    public R<List<TraceSpan>> spans(@PathVariable String threadId) {
        return R.ok(traceRecorder.spans(threadId));
    }

    /** 人类可读的决策链文本 */
    @GetMapping("/{threadId}/text")
    public R<String> text(@PathVariable String threadId) {
        return R.ok(traceRecorder.render(threadId));
    }

    /** 手动落库（正常情况按阈值自动落库，用于排查时强制刷新） */
    @PostMapping("/{threadId}/flush")
    public R<Boolean> flush(@PathVariable String threadId) {
        traceRecorder.flush(threadId);
        return R.ok(true);
    }
}
