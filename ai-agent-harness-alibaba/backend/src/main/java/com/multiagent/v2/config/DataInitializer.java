package com.multiagent.v2.config;

import com.multiagent.v2.common.entity.BaseEntity;
import com.multiagent.v2.config.agent.AgentDefinition;
import com.multiagent.v2.config.agent.ProductArchitectAgent;
import com.multiagent.v2.config.agent.UIDesignerAgent;
import com.multiagent.v2.config.agent.FullStackDeveloperAgent;
import com.multiagent.v2.config.agent.QualityAssuranceAgent;
import com.multiagent.v2.config.agent.ContentPlannerAgent;
import com.multiagent.v2.config.agent.VisualCreatorAgent;
import com.multiagent.v2.config.agent.UITestAgent;
import com.multiagent.v2.config.tool.FileOperationTools;
import com.multiagent.v2.config.tool.ImageGenerationTools;
import com.multiagent.v2.config.tool.PreviewTools;
import com.multiagent.v2.config.tool.TerminalTools;
import com.multiagent.v2.config.tool.ToolTemplate;
import com.multiagent.v2.config.tool.WebSearchTools;
import com.multiagent.v2.config.tool.BrowserTools;
import com.multiagent.v2.config.tool.UITestTools;
import com.multiagent.v2.entity.AgentEntity;
import com.multiagent.v2.entity.ModelConfigEntity;
import com.multiagent.v2.entity.ToolEntity;
import com.multiagent.v2.entity.WorkspaceEntity;
import com.multiagent.v2.repository.AgentRepository;
import com.multiagent.v2.repository.ModelConfigRepository;
import com.multiagent.v2.repository.ToolRepository;
import com.multiagent.v2.repository.WorkspaceRepository;
import com.multiagent.v2.service.ModelConfigService;

import cn.hutool.json.JSONUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final ModelConfigService modelConfigService;
    private final AgentRepository agentRepository;
    private final ModelConfigRepository modelConfigRepository;
    private final WorkspaceRepository workspaceRepository;
    private final ToolRepository toolRepository;

    @Override
    public void run(String... args) {
        log.info("Initializing default data for V2...");
        // 已有库先把历史模型配置迁移到统一口径（agnes），再决定是否初始化默认数据
        migrateLegacyModelConfigs();
        modelConfigService.initDefaultConfigs();
        initDefaultAgents();
        initDefaultWorkspaces();
        initBuiltinTools();
        log.info("Default data initialization completed.");
    }

    /**
     * 存量数据迁移：把历史的小米 / 火山 CodingPlan 配置和已绑定这些配置的智能体，
     * 统一指向 agnes-3.0-flash（与 ownrag-java 同一口径）。
     *
     * <p>幂等：已经指向 agnes 时不做任何改动。</p>
     */
    @Transactional
    public void migrateLegacyModelConfigs() {
        List<ModelConfigEntity> configs = modelConfigRepository.findByStatusNot(BaseEntity.Status.DELETED);

        ModelConfigEntity target = configs.stream()
                .filter(c -> c.getBaseUrl() != null && c.getBaseUrl().contains("agnes"))
                .findFirst()
                .orElse(null);

        if (target == null) {
            ModelConfigEntity legacy = configs.stream()
                    .filter(c -> c.getProvider() == ModelConfigEntity.ProviderType.XIAOMI_CODING_PLAN
                            || c.getProvider() == ModelConfigEntity.ProviderType.VOLCENGINE_CODING_PLAN)
                    .findFirst()
                    .orElse(null);
            if (legacy == null) {
                // 空库或已是新配置，交给 initDefaultConfigs 处理
                return;
            }
            legacy.setName("Agnes 开放平台");
            legacy.setDescription("agnes-3.0-flash（与 ownrag-java 同一口径，OpenAI 兼容）");
            legacy.setProvider(ModelConfigEntity.ProviderType.OPENAI_COMPATIBLE);
            legacy.setBaseUrl(ModelConfigService.DEFAULT_BASE_URL);
            legacy.setApiKeyRef("${AGNES_API_KEY}");
            legacy.setParameters("{\"default_model\":\"" + ModelConfigService.DEFAULT_MODEL + "\"}");
            target = modelConfigRepository.save(legacy);
            log.info("[模型迁移] 配置 {} 已切换为 {} @ {}", legacy.getId(),
                    ModelConfigService.DEFAULT_MODEL, ModelConfigService.DEFAULT_BASE_URL);
        }

        // 其余遗留配置置为停用，避免被误选
        String targetId = String.valueOf(target.getId());
        for (ModelConfigEntity config : configs) {
            if (config.getId().equals(target.getId())) {
                continue;
            }
            if (config.getBaseUrl() != null && !config.getBaseUrl().contains("agnes") && config.getEnabled()) {
                config.setEnabled(false);
                modelConfigRepository.save(config);
                log.info("[模型迁移] 停用遗留模型配置 {} ({})", config.getName(), config.getBaseUrl());
            }
        }

        // 智能体统一指向新配置
        for (AgentEntity agent : agentRepository.findByStatusNot(BaseEntity.Status.DELETED)) {
            boolean modelChanged = !ModelConfigService.DEFAULT_MODEL.equals(agent.getModelName());
            boolean configChanged = !targetId.equals(agent.getModelConfigId());
            if (!modelChanged && !configChanged) {
                continue;
            }
            agent.setModelName(ModelConfigService.DEFAULT_MODEL);
            agent.setProvider(ModelConfigEntity.ProviderType.OPENAI_COMPATIBLE.name());
            agent.setModelConfigId(targetId);
            agentRepository.save(agent);
            log.info("[模型迁移] 智能体 {} -> {} (configId={})", agent.getName(),
                    ModelConfigService.DEFAULT_MODEL, targetId);
        }
    }

    @Transactional
    public void initDefaultAgents() {
        if (agentRepository.countByIsDefaultTrue() > 0) {
            log.info("默认智能体已存在，跳过初始化");
            return;
        }

        ModelConfigEntity defaultConfig = modelConfigRepository
                .findByProvider(ModelConfigEntity.ProviderType.OPENAI_COMPATIBLE)
                .stream().findFirst()
                .orElseGet(() -> modelConfigRepository.findAll().stream().findFirst().orElse(null));

        String modelConfigId = defaultConfig != null ? String.valueOf(defaultConfig.getId()) : null;
        String provider = ModelConfigEntity.ProviderType.OPENAI_COMPATIBLE.name();
        String modelName = ModelConfigService.DEFAULT_MODEL;

        List<AgentDefinition> definitions = List.of(
                ProductArchitectAgent.getDefinition(),
                UIDesignerAgent.getDefinition(),
                FullStackDeveloperAgent.getDefinition(),
                QualityAssuranceAgent.getDefinition(),
                ContentPlannerAgent.getDefinition(),
                VisualCreatorAgent.getDefinition(),
                UITestAgent.getDefinition()
        );

        List<AgentEntity> agents = definitions.stream()
                .map(def -> def.toEntity(modelConfigId, provider, modelName))
                .toList();

        agentRepository.saveAll(agents);
        log.info("成功初始化 {} 个默认智能体 (基于 Spring AI Alibaba ReactAgent)", agents.size());
    }

    @Transactional
    public void initDefaultWorkspaces() {
        if (workspaceRepository.existsByIsDefault(true)) {
            log.info("默认工作空间已存在，跳过初始化");
            return;
        }

        List<AgentEntity> defaultAgents = agentRepository.findByStatusNot(BaseEntity.Status.DELETED)
                .stream()
                .filter(AgentEntity::getIsDefault)
                .collect(Collectors.toList());
        Map<String, Long> agentNameToId = defaultAgents.stream()
                .collect(Collectors.toMap(AgentEntity::getName, AgentEntity::getId));

        createWorkspace("顺序开发流水线", "产品架构师→UI设计师→全栈开发→质量保障，顺序执行",
                WorkspaceEntity.CollaborationMode.SEQUENTIAL, agentNameToId,
                List.of("产品架构师", "UI设计师", "全栈开发工程师", "质量保障工程师"));

        createWorkspace("并行评审工作台", "多角色并行评审同一需求，汇总意见",
                WorkspaceEntity.CollaborationMode.PARALLEL, agentNameToId,
                List.of("产品架构师", "UI设计师", "全栈开发工程师", "质量保障工程师"));

        createWorkspace("智能路由助手", "根据问题类型自动路由到最合适的智能体",
                WorkspaceEntity.CollaborationMode.ROUTING, agentNameToId,
                List.of("产品架构师", "UI设计师", "全栈开发工程师", "质量保障工程师", "内容策划师", "视觉创作者"));

        createWorkspace("迭代优化循环", "循环执行直到质量达标",
                WorkspaceEntity.CollaborationMode.LOOP, agentNameToId,
                List.of("全栈开发工程师", "质量保障工程师"));

        createWorkspace("主管协调模式", "主管智能体协调子智能体完成复杂任务",
                WorkspaceEntity.CollaborationMode.SUPERVISOR, agentNameToId,
                List.of("产品架构师", "全栈开发工程师", "质量保障工程师"));

        log.info("成功初始化默认工作空间 (含 LOOP 模式)");
    }

    @Transactional
    public void initBuiltinTools() {
        initFileTools();
        initTerminalTools();
        initSearchTools();
        initPreviewTools();
        initBrowserTools();
        initUITestTools();
        initImageGenerationTools();
    }

    private void initFileTools() {
        List<ToolTemplate> templates = List.of(
                FileOperationTools.getCreateFileTemplate(),
                FileOperationTools.getReadFileTemplate(),
                FileOperationTools.getListFilesTemplate(),
                FileOperationTools.getEditFileTemplate(),
                FileOperationTools.getDeleteFileTemplate());

        if (toolRepository.findByCategoryAndStatusNot(ToolEntity.ToolCategory.BUILTIN_FILE, BaseEntity.Status.DELETED).isEmpty()) {
            templates.forEach(t -> toolRepository.save(t.toEntity()));
            log.info("成功初始化文件工具");
            return;
        }

        // 已有数据：代码里的 schema 变了（如 file_edit 2.1.0 增加三级匹配参数），
        // ddl-auto 只建表不改行，必须按 version 主动同步，否则模型仍按旧 schema 传参。
        int synced = 0;
        for (ToolTemplate template : templates) {
            if (syncBuiltinTool(ToolEntity.ToolCategory.BUILTIN_FILE, template)) {
                synced++;
            }
        }
        log.info("文件工具已存在，schema 同步 {} 个", synced);
    }

    /**
     * 按 functionName 匹配已有内置工具，版本不一致时覆盖描述与 schema。
     */
    private boolean syncBuiltinTool(ToolEntity.ToolCategory category, ToolTemplate template) {
        ToolEntity incoming = template.toEntity();
        for (ToolEntity existing : toolRepository.findByCategoryAndStatusNot(category, BaseEntity.Status.DELETED)) {
            if (!incoming.getFunctionName().equals(existing.getFunctionName())) {
                continue;
            }
            String incomingVersion = incoming.getVersion();
            if (incomingVersion != null && !incomingVersion.equals(existing.getVersion())) {
                log.info("[工具同步] {} schema {} -> {}", existing.getFunctionName(),
                        existing.getVersion(), incomingVersion);
                existing.setName(incoming.getName());
                existing.setDescription(incoming.getDescription());
                existing.setInputSchema(incoming.getInputSchema());
                existing.setOutputSchema(incoming.getOutputSchema());
                existing.setVersion(incomingVersion);
                toolRepository.save(existing);
                return true;
            }
        }
        return false;
    }

    private void initTerminalTools() {
        if (!toolRepository.findByCategoryAndStatusNot(ToolEntity.ToolCategory.BUILTIN_TERMINAL, BaseEntity.Status.DELETED).isEmpty()) {
            log.info("终端工具已存在，跳过初始化");
            return;
        }

        toolRepository.save(TerminalTools.getExecuteCommandTemplate().toEntity());
        log.info("成功初始化终端工具");
    }

    private void initSearchTools() {
        if (!toolRepository.findByCategoryAndStatusNot(ToolEntity.ToolCategory.BUILTIN_SEARCH, BaseEntity.Status.DELETED).isEmpty()) {
            log.info("搜索工具已存在，跳过初始化");
            return;
        }

        toolRepository.save(WebSearchTools.getWebSearchTemplate().toEntity());
        log.info("成功初始化搜索工具");
    }

    private void initPreviewTools() {
        if (!toolRepository.findByCategoryAndStatusNot(ToolEntity.ToolCategory.BUILTIN_PREVIEW, BaseEntity.Status.DELETED).isEmpty()) {
            log.info("预览工具已存在，跳过初始化");
            return;
        }

        toolRepository.save(PreviewTools.getOpenPreviewTemplate().toEntity());
        log.info("成功初始化预览工具");
    }

    private void initBrowserTools() {
        if (!toolRepository.findByCategoryAndStatusNot(ToolEntity.ToolCategory.BUILTIN_BROWSER, BaseEntity.Status.DELETED).isEmpty()) {
            log.info("浏览器工具已存在，跳过初始化");
            return;
        }

        toolRepository.save(BrowserTools.getNavigateTemplate().toEntity());
        toolRepository.save(BrowserTools.getScreenshotTemplate().toEntity());
        toolRepository.save(BrowserTools.getGetContentTemplate().toEntity());
        toolRepository.save(BrowserTools.getClickTemplate().toEntity());
        toolRepository.save(BrowserTools.getFillTemplate().toEntity());
        toolRepository.save(BrowserTools.getGetElementInfoTemplate().toEntity());
        toolRepository.save(BrowserTools.getCloseSessionTemplate().toEntity());
        log.info("成功初始化浏览器工具");
    }

    private void initUITestTools() {
        if (!toolRepository.findByCategoryAndStatusNot(ToolEntity.ToolCategory.BUILTIN_UI_TEST, BaseEntity.Status.DELETED).isEmpty()) {
            log.info("UI测试工具已存在，跳过初始化");
            return;
        }

        toolRepository.save(UITestTools.getAnalyzeLayoutTemplate().toEntity());
        toolRepository.save(UITestTools.getCheckElementsTemplate().toEntity());
        log.info("成功初始化UI测试工具");
    }

    private void initImageGenerationTools() {
        if (!toolRepository.findByCategoryAndStatusNot(ToolEntity.ToolCategory.BUILTIN_IMAGE, BaseEntity.Status.DELETED).isEmpty()) {
            log.info("图片生成工具已存在，跳过初始化");
            return;
        }

        toolRepository.save(ImageGenerationTools.getTextToImageTemplate().toEntity());
        toolRepository.save(ImageGenerationTools.getImageToImageTemplate().toEntity());
        toolRepository.save(ImageGenerationTools.getMultiImageGenerationTemplate().toEntity());
        log.info("成功初始化图片生成工具（Agnes Image 2.5 Flash）");
    }

    private void createWorkspace(String name, String description,
                                  WorkspaceEntity.CollaborationMode mode,
                                  Map<String, Long> agentNameToId,
                                  List<String> agentNames) {
        WorkspaceEntity workspace = new WorkspaceEntity();
        workspace.setName(name);
        workspace.setDescription(description);
        workspace.setMode(mode);
        workspace.setIsDefault(true);

        List<Map<String, Object>> bindings = agentNames.stream()
                .filter(agentNameToId::containsKey)
                .map(agentName -> Map.<String, Object>of(
                        "agentId", agentNameToId.get(agentName),
                        "agentName", agentName,
                        "role", "participant"
                ))
                .toList();

        workspace.setAgentBindings(JSONUtil.toJsonStr(bindings));
        workspaceRepository.save(workspace);
    }
}
