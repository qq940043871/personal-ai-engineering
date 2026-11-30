package com.openclaw.harness.loop;

/**
 * Main Loop 执行结果（Python 版 LoopResult）。
 */
public class LoopResult {

    private final LoopStatus status;
    private final String content;
    private final LoopStats stats;
    private final Throwable error;

    public LoopResult(LoopStatus status, String content, LoopStats stats) {
        this(status, content, stats, null);
    }

    public LoopResult(LoopStatus status, String content, LoopStats stats, Throwable error) {
        this.status = status;
        this.content = content;
        this.stats = stats;
        this.error = error;
    }

    public boolean isSuccess() {
        return status == LoopStatus.COMPLETED;
    }

    public LoopStatus getStatus() {
        return status;
    }

    public String getContent() {
        return content;
    }

    public LoopStats getStats() {
        return stats;
    }

    public Throwable getError() {
        return error;
    }
}
