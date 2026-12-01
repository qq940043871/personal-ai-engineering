package com.multiagent.v2.config.trace;

import lombok.Data;

/**
 * 一个可观测节点：一次模型调用或一次工具调用。
 */
@Data
public class TraceSpan {

    /** 所属执行线程 */
    private String threadId;

    /** 线程内序号，从 1 开始 */
    private int seq;

    /** MODEL / TOOL */
    private String type;

    private Long agentId;

    private String agentName;

    /** 模型名或工具名 */
    private String name;

    /** success / error */
    private String status = "success";

    private long startAt;

    private long durationMs;

    private Integer promptTokens;

    private Integer completionTokens;

    private Integer totalTokens;

    /** 本次模型调用看到的消息数（判断是否被压缩） */
    private Integer contextMessages;

    /** 本次模型调用可用的工具数 */
    private Integer availableTools;

    /** 输入摘要 */
    private String inputSummary;

    /** 输出摘要 */
    private String outputSummary;

    private String error;
}
