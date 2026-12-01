package com.multiagent.v2.config.trace;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 决策链追踪配置（agent.trace.*）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "agent.trace")
public class AgentTraceProperties {

    private boolean enabled = true;

    /** 单线程最多保留的 span 数，超出丢弃最旧的 */
    private int maxSpansPerThread = 500;

    /** 每累积多少个 span 落库一次 */
    private int flushEvery = 20;

    /** 摘要截断长度 */
    private int summaryLength = 240;
}
