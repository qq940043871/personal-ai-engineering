package com.openclaw.harness.web;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Consumer;

import com.openclaw.harness.compactor.ContextCompactor;
import com.openclaw.harness.config.HarnessProperties;
import com.openclaw.harness.cost.CostTracker;
import com.openclaw.harness.loop.MainLoop;
import com.openclaw.harness.loop.StatefulMainLoop;
import com.openclaw.harness.memory.MemoryManager;
import com.openclaw.harness.middleware.MiddlewareChain;
import com.openclaw.harness.middleware.ShellGuardMiddleware;
import com.openclaw.harness.prompt.PromptBuilder;
import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.reminder.SystemReminders;
import com.openclaw.harness.session.SessionManager;
import com.openclaw.harness.tools.FilesystemTools;
import com.openclaw.harness.tools.ShellTool;
import com.openclaw.harness.tools.ToolRegistry;
import com.openclaw.harness.tracer.Tracer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 运行时装配（对应 Python 版 main.py / web.py 的启动装配逻辑）：
 * Provider → ToolRegistry → MainLoop → SessionManager → CostTracker → Tracer。
 */
@Configuration
public class HarnessRuntime {

    private final HarnessProperties properties;

    @Autowired
    public HarnessRuntime(HarnessProperties properties) {
        this.properties = properties;
    }

    @Bean
    public BaseProvider provider() {
        return properties.resolveProvider();
    }

    @Bean
    public ToolRegistry toolRegistry() {
        ToolRegistry registry = new ToolRegistry();
        FilesystemTools.registerAll(registry, properties.getWorkspace());
        ShellTool.registerAll(registry, properties.getWorkspace(), 300);
        return registry;
    }

    @Bean
    public ContextCompactor contextCompactor() {
        // 阶梯降级默认参数：128k 窗口 / 32k 保留 / 最近 6 轮保留，超 85% 触发压缩
        return new ContextCompactor();
    }

    @Bean
    public PromptBuilder promptBuilder() {
        return new PromptBuilder(properties.getWorkspace())
                .loadAgentsMd()
                .loadIdentity();
    }

    @Bean
    public CostTracker costTracker() {
        return new CostTracker();
    }

    @Bean
    public Tracer tracer() {
        return Tracer.createDefault();
    }

    @Bean
    public SessionManager sessionManager() {
        return new SessionManager(Paths.get(properties.getWorkspace()).resolve("sessions"));
    }

    @Bean
    public MemoryManager memoryManager() {
        return new MemoryManager(properties.getWorkspace());
    }

    @Bean
    public SystemReminders systemReminders() {
        return new SystemReminders();
    }

    @Bean
    public MiddlewareChain middlewareChain() {
        // ShellGuard：run_command 的危险命令拦截（rm -rf /、git push --force、format …）
        return new MiddlewareChain().add(new ShellGuardMiddleware());
    }

    /** 新建 MainLoop（每次任务一个实例；自动压缩 + ShellGuard 中间件）。 */
    @Bean
    public MainLoop mainLoop(BaseProvider provider, ToolRegistry toolRegistry,
                             PromptBuilder promptBuilder, CostTracker costTracker,
                             Tracer tracer, ContextCompactor contextCompactor,
                             MiddlewareChain middlewareChain) {
        HarnessProperties.Agent agent = properties.getAgent();
        return new MainLoop(provider, toolRegistry, promptBuilder.build(),
                agent.getMaxTurns(), agent.getMaxTokensPerTurn(), agent.getTokenBudget(),
                null, null, costTracker, tracer)
                .withCompaction(contextCompactor)
                .withMiddleware(middlewareChain);
    }

    /** 有状态 MainLoop（按会话复用，跨任务保留历史；自动压缩 + ShellGuard）。 */
    @Bean
    public StatefulMainLoop statefulMainLoop(BaseProvider provider, ToolRegistry toolRegistry,
                                             PromptBuilder promptBuilder, CostTracker costTracker,
                                             Tracer tracer, ContextCompactor contextCompactor,
                                             MiddlewareChain middlewareChain) {
        HarnessProperties.Agent agent = properties.getAgent();
        return new StatefulMainLoop(provider, toolRegistry, promptBuilder.build(),
                agent.getMaxTurns(), agent.getMaxTokensPerTurn(), agent.getTokenBudget(),
                null, null, costTracker, tracer, contextCompactor, middlewareChain);
    }

    /** 会话切换时重建 StatefulMainLoop（从 messages.jsonl 恢复历史）。 */
    public static StatefulMainLoop restoreStateful(BaseProvider provider, ToolRegistry toolRegistry,
                                                    PromptBuilder promptBuilder, String systemPrompt,
                                                    java.util.List<java.util.Map<String, Object>> messages,
                                                    CostTracker costTracker, Tracer tracer) {
        StatefulMainLoop loop = new StatefulMainLoop(provider, toolRegistry, systemPrompt,
                50, 8192, null, null, null, costTracker, tracer);
        loop.setPersistentMessages(messages);
        return loop;
    }
}
