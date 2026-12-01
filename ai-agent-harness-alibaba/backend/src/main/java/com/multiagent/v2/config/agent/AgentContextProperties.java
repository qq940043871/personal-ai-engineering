package com.multiagent.v2.config.agent;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 上下文压缩配置（agent.context.*）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "agent.context")
public class AgentContextProperties {

    /** 总开关 */
    private boolean enabled = true;

    /** 累计消息超过该 token 数触发 LLM 摘要压缩 */
    private int maxTokensBeforeSummary = 24000;

    /** 压缩后保留的近期消息条数 */
    private int messagesToKeep = 8;

    /** 始终保留首条用户消息 */
    private boolean keepFirstUserMessage = true;

    /** 摘要提示词；为空使用框架默认 */
    private String summaryPrompt;

    /** 工具消息累计条数触发上下文清理 */
    private int toolTrigger = 20;

    /** 每次清理至少清掉的工具消息条数 */
    private int clearAtLeast = 5;

    /** 清理时保留的最近工具消息条数 */
    private int keepRecent = 6;

    /** 单条工具结果超过该 token 数则落盘换占位；0 表示关闭 */
    private int largeResultTokenLimit = 8000;
}
