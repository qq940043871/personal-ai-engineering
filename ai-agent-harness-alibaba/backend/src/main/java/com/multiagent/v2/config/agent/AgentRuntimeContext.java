package com.multiagent.v2.config.agent;

import lombok.Builder;
import lombok.Getter;
import lombok.ToString;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Agent 运行时上下文：收敛 threadId / workspaceId / agentId / SSE 通道 / 事件消费者，
 * 替代 AgentFactory 上原本分散的多个重载参数。
 *
 * <p>threadId 是追踪与成本归集的主键，跨 agent 共享一次执行。</p>
 */
@Getter
@Builder
@ToString(of = {"threadId", "workspaceId", "agentId", "agentName"})
public class AgentRuntimeContext {

    /** 一次执行的会话/线程标识（追踪、成本归集主键） */
    private final String threadId;

    /** 工作空间 ID（工具沙箱、路径解析） */
    private final Long workspaceId;

    /** 智能体 ID */
    private final Long agentId;

    /** 智能体名称（SSE 事件里区分来源） */
    private final String agentName;

    /** SSE 通道，非空时启用真实流式 */
    private final SseEmitter emitter;

    public static AgentRuntimeContext empty() {
        return AgentRuntimeContext.builder().build();
    }

    public static AgentRuntimeContext of(Long workspaceId) {
        return AgentRuntimeContext.builder().workspaceId(workspaceId).build();
    }

    public static AgentRuntimeContext of(Long workspaceId, String threadId, SseEmitter emitter) {
        return AgentRuntimeContext.builder()
                .workspaceId(workspaceId)
                .threadId(threadId)
                .emitter(emitter)
                .build();
    }

    public boolean hasEmitter() {
        return emitter != null;
    }
}
