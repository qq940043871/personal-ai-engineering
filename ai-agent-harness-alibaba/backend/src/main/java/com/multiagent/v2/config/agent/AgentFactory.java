package com.multiagent.v2.config.agent;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.multiagent.v2.common.entity.BaseEntity;
import com.multiagent.v2.entity.AgentEntity;
import com.multiagent.v2.entity.ModelConfigEntity;
import com.multiagent.v2.entity.ToolEntity;
import com.multiagent.v2.repository.ToolRepository;
import com.multiagent.v2.service.ToolExecutorService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.Builder;
import com.alibaba.cloud.ai.graph.agent.hook.Hook;
import com.alibaba.cloud.ai.graph.agent.hook.TokenCounter;
import com.alibaba.cloud.ai.graph.agent.hook.hip.HumanInTheLoopHook;
import com.alibaba.cloud.ai.graph.agent.hook.hip.ToolConfig;
import com.alibaba.cloud.ai.graph.agent.hook.modelcalllimit.ModelCallLimitHook;
import com.alibaba.cloud.ai.graph.agent.hook.skills.SkillsAgentHook;
import com.alibaba.cloud.ai.graph.agent.hook.summarization.SummarizationHook;
import com.alibaba.cloud.ai.graph.agent.interceptor.Interceptor;
import com.alibaba.cloud.ai.graph.agent.interceptor.contextediting.ContextEditingInterceptor;
import com.multiagent.v2.config.hook.LoggingAgentHook;
import com.multiagent.v2.config.hook.LoggingModelHook;
import com.multiagent.v2.config.hook.SseAgentHook;
import com.multiagent.v2.config.hook.SseModelHook;
import com.multiagent.v2.config.interceptor.CostTrackingInterceptor;
import com.multiagent.v2.config.interceptor.LoggingToolInterceptor;
import com.multiagent.v2.config.interceptor.SseToolInterceptor;
import com.multiagent.v2.config.interceptor.TraceModelInterceptor;
import com.multiagent.v2.config.interceptor.TraceToolInterceptor;
import com.multiagent.v2.service.ModelConfigService;
import com.multiagent.v2.service.cost.CostTrackingService;
import com.multiagent.v2.service.trace.AgentTraceRecorder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;



import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class AgentFactory {

    private final RestClient.Builder restClientBuilder;
    private final ToolRepository toolRepository;
    private final ToolExecutorService toolExecutorService;
    private final SkillsAgentHook skillsAgentHook;
    private final AgentContextProperties contextProperties;
    private final AgentTraceRecorder traceRecorder;
    private final CostTrackingService costTrackingService;

    /**
     * HITL（人工在环）开关。默认关闭：框架的中断需要 checkpoint saver 与恢复流程配合，
     * 未配置时中断后无法续跑，贸然开启会让执行卡死。
     */
    @Value("${agent.hitl.enabled:false}")
    private boolean hitlEnabled = false;

    public AgentFactory(RestClient.Builder restClientBuilder, ToolRepository toolRepository, 
                       @Lazy ToolExecutorService toolExecutorService,
                       @org.springframework.beans.factory.annotation.Autowired(required = false) 
                       SkillsAgentHook skillsAgentHook,
                       AgentContextProperties contextProperties,
                       AgentTraceRecorder traceRecorder,
                       CostTrackingService costTrackingService) {
        this.restClientBuilder = restClientBuilder;
        this.toolRepository = toolRepository;
        this.toolExecutorService = toolExecutorService;
        this.skillsAgentHook = skillsAgentHook;
        this.contextProperties = contextProperties;
        this.traceRecorder = traceRecorder;
        this.costTrackingService = costTrackingService;
    }

    public ReactAgent createReactAgent(AgentEntity agentEntity, ChatModel chatModel) {
        return createReactAgent(agentEntity, chatModel, AgentRuntimeContext.builder()
                .agentId(agentEntity.getId()).agentName(agentEntity.getName()).build());
    }

    public ReactAgent createReactAgent(AgentEntity agentEntity, ChatModel chatModel, Long workspaceId) {
        return createReactAgent(agentEntity, chatModel, AgentRuntimeContext.builder()
                .workspaceId(workspaceId)
                .agentId(agentEntity.getId()).agentName(agentEntity.getName()).build());
    }

    public ReactAgent createReactAgent(AgentEntity agentEntity, ChatModel chatModel,
                                       Long workspaceId, SseEmitter emitter, String threadId) {
        return createReactAgent(agentEntity, chatModel, AgentRuntimeContext.builder()
                .workspaceId(workspaceId)
                .threadId(threadId)
                .emitter(emitter)
                .agentId(agentEntity.getId())
                .agentName(agentEntity.getName())
                .build());
    }

    /**
     * 核心构建方法：所有增强能力（上下文压缩 / 决策链追踪 / 成本核算）都在这里装配。
     */
    public ReactAgent createReactAgent(AgentEntity agentEntity, ChatModel chatModel, AgentRuntimeContext ctx) {
        Long workspaceId = ctx.getWorkspaceId();
        SseEmitter emitter = ctx.getEmitter();
        String systemPrompt = agentEntity.getSystemPrompt() != null
                ? agentEntity.getSystemPrompt()
                : agentEntity.getPersona();

        String description = agentEntity.getDescription() != null
                ? agentEntity.getDescription()
                : agentEntity.getName();

        Integer maxIterations = agentEntity.getMaxIterations();
        if (maxIterations == null || maxIterations <= 0) {
            maxIterations = 10; // 默认最大 10 次
        }

        log.info("[AgentFactory] Creating ReactAgent: name={}, workspaceId={}, hasSystemPrompt={}, maxTokens={}, maxIterations={}, hasEmitter={}",
                agentEntity.getName(),
                workspaceId,
                systemPrompt != null && !systemPrompt.isBlank(),
                agentEntity.getMaxTokens(),
                maxIterations,
                emitter != null);
        
        // 如果提供了 emitter，包装 ChatModel 来捕获真实流式
        ChatModel modelToUse = chatModel;
        if (emitter != null) {
            log.info("[AgentFactory] 包装 ChatModel 来支持真实流式，agentName={}", agentEntity.getName());
            modelToUse = new StreamInterceptingChatModel(
                    chatModel, 
                    emitter, 
                    agentEntity.getName(), 
                    agentEntity.getId(),
                    ctx.getThreadId()
            );
        }

        Builder builder = ReactAgent.builder()
                .name(agentEntity.getName())
                .description(description)
                .model(modelToUse);

        if (systemPrompt != null && !systemPrompt.isBlank()) {
            builder.systemPrompt(systemPrompt);
        }

        // 绑定 tools
        List<ToolCallback> toolCallbacks = resolveTools(agentEntity, workspaceId);
        if (!toolCallbacks.isEmpty()) {
            builder.tools(toolCallbacks.toArray(new ToolCallback[0]));
            log.info("[AgentFactory] Agent {} 已绑定 {} 个工具: {}", agentEntity.getName(), toolCallbacks.size(),
                    toolCallbacks.stream().map(tc -> {
                        try {
                            // 尝试获取工具名称
                            java.lang.reflect.Method method = tc.getClass().getMethod("name");
                            return (String) method.invoke(tc);
                        } catch (Exception e) {
                            return "unknown-tool";
                        }
                    }).toList());
        } else {
            log.warn("[AgentFactory] Agent {} 没有绑定任何工具！", agentEntity.getName());
        }

        // 添加 Hooks
        List<Hook> hooks = new ArrayList<>();
        
        // 日志 Hooks
        hooks.add(new LoggingAgentHook());
        hooks.add(new LoggingModelHook());
        
        // SSE Hooks (如果提供了 emitter)
        if (emitter != null) {
            hooks.add(new SseAgentHook(emitter, agentEntity.getName(), agentEntity.getId()));
            hooks.add(new SseModelHook(emitter, agentEntity.getName(), agentEntity.getId()));
            log.info("[AgentFactory] Agent {} 已配置 SSE Hooks", agentEntity.getName());
        }
        
        // Skills hook
        if (skillsAgentHook != null) {
            hooks.add(skillsAgentHook);
            log.info("[AgentFactory] Agent {} 已配置 SkillsAgentHook", agentEntity.getName());
        }

        // 上下文压缩 Hook（LLM 摘要）：累计消息超阈值时把早前对话折叠成摘要
        if (contextProperties.isEnabled() && contextProperties.getMaxTokensBeforeSummary() > 0) {
            hooks.add(buildSummarizationHook(chatModel));
            log.info("[AgentFactory] Agent {} 已配置 SummarizationHook (阈值 {} tokens, 保留 {} 条)",
                    agentEntity.getName(),
                    contextProperties.getMaxTokensBeforeSummary(),
                    contextProperties.getMessagesToKeep());
        }

        // 模型调用上限：把 agentEntity.maxIterations 落成真正的熔断，防死循环烧钱
        if (agentEntity.getMaxIterations() != null && agentEntity.getMaxIterations() > 0) {
            hooks.add(ModelCallLimitHook.builder()
                    .threadLimit(agentEntity.getMaxIterations())
                    .exitBehavior(ModelCallLimitHook.ExitBehavior.END)
                    .build());
        }

        // HITL 人工在环（默认关闭，见 agent.hitl.enabled）
        if (hitlEnabled) {
            HumanInTheLoopHook hitlHook = parseHitlHook(agentEntity);
            if (hitlHook != null) {
                hooks.add(hitlHook);
                log.info("[AgentFactory] Agent {} 已启用 HITL 钩子", agentEntity.getName());
            }
        }
        
        if (!hooks.isEmpty()) {
            builder.hooks(hooks);
        }

        // 添加 Interceptors（顺序即嵌套顺序：先追踪、再成本、再上下文清理、最后工具日志/SSE）
        List<Interceptor> interceptors = new ArrayList<>();

        // 决策链追踪
        if (traceRecorder != null && traceRecorder.isEnabled()) {
            interceptors.add(new TraceModelInterceptor(traceRecorder, ctx.getThreadId(),
                    agentEntity.getId(), agentEntity.getName()));
            interceptors.add(new TraceToolInterceptor(traceRecorder, ctx.getThreadId(),
                    agentEntity.getId(), agentEntity.getName()));
        }

        // 成本核算
        if (costTrackingService != null) {
            String modelName = agentEntity.getModelName() != null && !agentEntity.getModelName().isBlank()
                    ? agentEntity.getModelName()
                    : ModelConfigService.DEFAULT_MODEL;
            interceptors.add(new CostTrackingInterceptor(costTrackingService, ctx.getThreadId(),
                    agentEntity.getId(), agentEntity.getName(), modelName));
        }

        // 上下文清理：清理历史工具消息的入参与大结果
        if (contextProperties.isEnabled() && contextProperties.getToolTrigger() > 0) {
            interceptors.add(ContextEditingInterceptor.builder()
                    .trigger(contextProperties.getToolTrigger())
                    .clearAtLeast(contextProperties.getClearAtLeast())
                    .keep(contextProperties.getKeepRecent())
                    .tokenCounter(TokenCounter.approximateMsgCounter())
                    .build());
            log.info("[AgentFactory] Agent {} 已配置 ContextEditingInterceptor (trigger={})",
                    agentEntity.getName(), contextProperties.getToolTrigger());
        }

        // 工具日志 Interceptor
        interceptors.add(new LoggingToolInterceptor());
        
        // SSE Tool Interceptor (如果提供了 emitter)
        if (emitter != null) {
            interceptors.add(new SseToolInterceptor(emitter, agentEntity.getName(), agentEntity.getId()));
            log.info("[AgentFactory] Agent {} 已配置 SSE Tool Interceptor", agentEntity.getName());
        }
        
        if (!interceptors.isEmpty()) {
            builder.interceptors(interceptors);
        }

        return builder.build();
    }

    /**
     * 根据 agentEntity 的 toolIds 解析并绑定工具
     */
    public List<ToolCallback> resolveTools(AgentEntity agentEntity) {
        return resolveTools(agentEntity, null);
    }

    /**
     * 根据 agentEntity 的 toolIds 解析并绑定工具
     */
    public List<ToolCallback> resolveTools(AgentEntity agentEntity, Long workspaceId) {
        List<ToolCallback> toolCallbacks = new ArrayList<>();
        
        if (agentEntity.getToolIds() == null || agentEntity.getToolIds().isBlank()) {
            log.info("[AgentFactory] Agent {} 没有配置工具", agentEntity.getName());
            return toolCallbacks;
        }

        try {
            List<Long> toolIds = JSONUtil.toList(agentEntity.getToolIds(), Long.class);
            log.info("[AgentFactory] Agent {} 配置的工具ID列表: {}", agentEntity.getName(), toolIds);
            
            List<ToolEntity> tools = toolRepository.findAllById(toolIds);
            log.info("[AgentFactory] 从数据库找到 {} 个工具", tools.size());
            
            for (ToolEntity tool : tools) {
                log.info("[AgentFactory] 处理工具: id={}, name={}, functionName={}, status={}", 
                        tool.getId(), tool.getName(), tool.getFunctionName(), tool.getStatus());
                
                if (tool.getStatus() == BaseEntity.Status.DELETED) {
                    log.warn("[AgentFactory] 跳过已删除的工具: {}", tool.getName());
                    continue;
                }
                
                ToolCallback toolCallback = createToolCallback(tool, workspaceId);
                if (toolCallback != null) {
                    toolCallbacks.add(toolCallback);
                    log.info("[AgentFactory] 成功加载工具: {} ({})", tool.getName(), tool.getFunctionName());
                } else {
                    log.error("[AgentFactory] 工具加载失败: {}", tool.getName());
                }
            }
        } catch (Exception e) {
            log.error("[AgentFactory] 解析工具失败: agentId={}, toolIds={}, error={}", 
                    agentEntity.getId(), agentEntity.getToolIds(), e.getMessage(), e);
        }
        
        log.info("[AgentFactory] Agent {} 最终加载了 {} 个工具", agentEntity.getName(), toolCallbacks.size());
        return toolCallbacks;
    }

    /**
     * 创建 ToolCallback
     */
    private ToolCallback createToolCallback(ToolEntity tool) {
        return createToolCallback(tool, null);
    }

    /**
     * 创建 ToolCallback
     */
    private ToolCallback createToolCallback(ToolEntity tool, Long workspaceId) {
        try {
            return FunctionToolCallback.builder(tool.getFunctionName(), (Map<String, Object> params, ToolContext context) -> {
                // 创建一个新的参数Map，避免修改原参数
                Map<String, Object> modifiedParams = new HashMap<>(params);
                // 注入 workspaceId
                modifiedParams.put("workspaceId", workspaceId);
                log.info("[AgentFactory] 注入 workspaceId 到工具参数: {}", workspaceId);
                
                Map<String, Object> result = toolExecutorService.execute(tool.getFunctionName(), modifiedParams);
                return JSONUtil.toJsonStr(result);
            })
            .description(tool.getDescription())
            .inputType(Map.class)
            .inputSchema(tool.getInputSchema())
            .build();
        } catch (Exception e) {
            log.error("[AgentFactory] 创建工具回调失败: toolName={}, error={}", tool.getName(), e.getMessage(), e);
            return null;
        }
    }

    public ReactAgent createReactAgent(String name, String systemPrompt, ChatModel chatModel) {
        Builder builder = ReactAgent.builder()
                .name(name)
                .description(name)
                .model(chatModel);

        if (systemPrompt != null && !systemPrompt.isBlank()) {
            builder.systemPrompt(systemPrompt);
        }

        // 添加 Hooks
        List<Hook> hooks = new ArrayList<>();
        
        // 日志 Hooks
        hooks.add(new LoggingAgentHook());
        hooks.add(new LoggingModelHook());
        log.info("[AgentFactory] Agent {} 已配置 Logging Hooks", name);
        
        // Skills hook
        if (skillsAgentHook != null) {
            hooks.add(skillsAgentHook);
            log.info("[AgentFactory] Agent {} 已配置 SkillsAgentHook", name);
        }
        
        if (!hooks.isEmpty()) {
            builder.hooks(hooks);
        }

        // 添加 Interceptors
        List<Interceptor> interceptors = new ArrayList<>();
        
        // 工具日志 Interceptor
        interceptors.add(new LoggingToolInterceptor());
        log.info("[AgentFactory] Agent {} 已配置 LoggingToolInterceptor", name);
        
        if (!interceptors.isEmpty()) {
            builder.interceptors(interceptors);
        }

        return builder.build();
    }

    /**
     * 构建摘要压缩 Hook。每次调用都新建实例（Hook 内部带计数/摘要缓存，不能做成单例）。
     */
    private SummarizationHook buildSummarizationHook(ChatModel chatModel) {
        SummarizationHook.Builder builder = SummarizationHook.builder()
                .model(chatModel)
                .maxTokensBeforeSummary(contextProperties.getMaxTokensBeforeSummary())
                .messagesToKeep(contextProperties.getMessagesToKeep())
                .keepFirstUserMessage(contextProperties.isKeepFirstUserMessage())
                .tokenCounter(TokenCounter.approximateMsgCounter());
        if (contextProperties.getSummaryPrompt() != null && !contextProperties.getSummaryPrompt().isBlank()) {
            builder.summaryPrompt(contextProperties.getSummaryPrompt());
        }
        return builder.build();
    }

    private HumanInTheLoopHook parseHitlHook(AgentEntity agentEntity) {
        String hooksConfig = agentEntity.getHooksConfig();
        if (hooksConfig == null || hooksConfig.isBlank()) {
            return null;
        }

        try {
            JSONObject config = JSONUtil.parseObj(hooksConfig);
            JSONObject hitlConfig = config.getJSONObject("humanInTheLoop");
            if (hitlConfig == null) {
                return null;
            }

            Boolean enabled = hitlConfig.getBool("enabled", false);
            if (!enabled) {
                return null;
            }

            HumanInTheLoopHook.Builder hookBuilder = HumanInTheLoopHook.builder();

            JSONArray approvalTools = hitlConfig.getJSONArray("approvalTools");
            if (approvalTools != null && !approvalTools.isEmpty()) {
                for (int i = 0; i < approvalTools.size(); i++) {
                    JSONObject toolConf = approvalTools.getJSONObject(i);
                    String toolName = toolConf.getStr("toolName");
                    String toolDesc = toolConf.getStr("description", "");
                    if (toolName != null && !toolName.isBlank()) {
                        hookBuilder.approvalOn(toolName, ToolConfig.builder()
                                .description(toolDesc)
                                .build());
                        log.info("[AgentFactory] HITL: 工具 {} 需要人工审批 - {}", toolName, toolDesc);
                    }
                }
            }

            return hookBuilder.build();
        } catch (Exception e) {
            log.warn("[AgentFactory] 解析 HITL 配置失败: {}", e.getMessage());
            return null;
        }
    }



    public ChatModel createChatModel(ModelConfigEntity modelConfig, String modelName, Double temperature, Integer maxTokens) {
        String resolvedBaseUrl = resolveEnvVar(modelConfig.getBaseUrl());
        String resolvedApiKey = resolveEnvVar(modelConfig.getApiKeyRef());

        resolvedBaseUrl = cleanBaseUrl(resolvedBaseUrl);

        log.info("Creating ChatModel with baseUrl: {}, modelName: {}", resolvedBaseUrl, modelName);

        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(resolvedBaseUrl)
                .apiKey(resolvedApiKey)
                .restClientBuilder(restClientBuilder)
                .build();

        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
                .model(modelName);
        if (temperature != null) {
            optionsBuilder.temperature(temperature);
        }
        if (maxTokens != null) {
            // 为工具调用预留足够的输出空间：仅在未显式配置时使用默认 40960
            Integer safeMaxTokens = maxTokens;
            optionsBuilder.maxTokens(safeMaxTokens);
            log.info("Setting maxTokens to: {}", safeMaxTokens);
        }

        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(optionsBuilder.build())
                .build();
    }

    public ChatModel createChatModel(String baseUrl, String apiKey, String modelName, Double temperature, Integer maxTokens) {
        baseUrl = cleanBaseUrl(baseUrl);

        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .restClientBuilder(restClientBuilder)
                .build();

        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
                .model(modelName);
        if (temperature != null) {
            optionsBuilder.temperature(temperature);
        }
        if (maxTokens != null) {
            // 为工具调用预留足够的输出空间，不要设置得太小
            Integer safeMaxTokens = Math.max(maxTokens, 2048);
            optionsBuilder.maxTokens(safeMaxTokens);
            log.info("Setting maxTokens to: {} (original: {})", safeMaxTokens, maxTokens);
        }

        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(optionsBuilder.build())
                .build();
    }

    private String cleanBaseUrl(String baseUrl) {
        if (baseUrl == null) {
            return baseUrl;
        }
        if (baseUrl.endsWith("/v1")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 3);
        }
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl;
    }

    public String resolveEnvVar(String value) {
        if (value == null || value.isBlank()) {
            return value;
        }

        String result = value;
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("\\$\\{([^}]+)\\}");
        java.util.regex.Matcher matcher = pattern.matcher(result);

        while (matcher.find()) {
            String envKey = matcher.group(1);
            String envValue = System.getenv(envKey);
            if (envValue != null) {
                result = result.replace("${" + envKey + "}", envValue);
            } else {
                log.warn("Environment variable {} not found, keeping original value", envKey);
            }
        }

        return result;
    }

    public String getDefaultModelName(ModelConfigEntity modelConfig) {
        if (modelConfig.getParameters() != null && !modelConfig.getParameters().isBlank()) {
            try {
                JSONObject params = JSONUtil.parseObj(modelConfig.getParameters());
                if (params.containsKey("default_model")) {
                    return params.getStr("default_model");
                }
            } catch (Exception e) {
                log.warn("Failed to parse model parameters", e);
            }
        }
        return ModelConfigService.DEFAULT_MODEL;
    }
}
