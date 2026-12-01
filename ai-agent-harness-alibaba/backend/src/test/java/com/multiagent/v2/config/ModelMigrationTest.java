package com.multiagent.v2.config;

import com.multiagent.v2.common.entity.BaseEntity;
import com.multiagent.v2.entity.AgentEntity;
import com.multiagent.v2.entity.ModelConfigEntity;
import com.multiagent.v2.repository.AgentRepository;
import com.multiagent.v2.repository.ModelConfigRepository;
import com.multiagent.v2.repository.ToolRepository;
import com.multiagent.v2.repository.WorkspaceRepository;
import com.multiagent.v2.service.ModelConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 存量数据迁移验证：老库（小米 CodingPlan + mimo 模型）启动后应被统一改写为 agnes。
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
class ModelMigrationTest {

    @Autowired
    private ModelConfigRepository modelConfigRepository;

    @Autowired
    private AgentRepository agentRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ToolRepository toolRepository;

    private DataInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new DataInitializer(mock(ModelConfigService.class), agentRepository,
                modelConfigRepository, workspaceRepository, toolRepository);
    }

    private ModelConfigEntity legacyConfig() {
        ModelConfigEntity legacy = new ModelConfigEntity();
        legacy.setName("小米 CodingPlan");
        legacy.setProvider(ModelConfigEntity.ProviderType.XIAOMI_CODING_PLAN);
        legacy.setBaseUrl("https://token-plan-cn.xiaomimimo.com/v1");
        legacy.setApiKeyRef("${XIAOMI_API_KEY}");
        legacy.setParameters("{\"default_model\":\"mimo-v2.5-pro\"}");
        legacy.setEnabled(true);
        return modelConfigRepository.save(legacy);
    }

    private AgentEntity legacyAgent(ModelConfigEntity config) {
        AgentEntity agent = new AgentEntity();
        agent.setName("产品架构师");
        agent.setProvider("XIAOMI_CODING_PLAN");
        agent.setModelName("mimo-v2.5-pro");
        agent.setModelConfigId(String.valueOf(config.getId()));
        return agentRepository.save(agent);
    }

    @Test
    @DisplayName("迁移：旧配置就地改写为 agnes，智能体同步指向")
    void migrateLegacyConfigAndAgents() {
        ModelConfigEntity legacy = legacyConfig();
        legacyAgent(legacy);

        initializer.migrateLegacyModelConfigs();

        List<ModelConfigEntity> configs = modelConfigRepository.findByStatusNot(BaseEntity.Status.DELETED);
        assertEquals(1, configs.size());
        ModelConfigEntity migrated = configs.get(0);
        assertEquals(ModelConfigEntity.ProviderType.OPENAI_COMPATIBLE, migrated.getProvider());
        assertTrue(migrated.getBaseUrl().contains("agnes-ai.com"));
        assertEquals("${AGNES_API_KEY}", migrated.getApiKeyRef());
        assertTrue(migrated.getParameters().contains(ModelConfigService.DEFAULT_MODEL));

        List<AgentEntity> agents = agentRepository.findByStatusNot(BaseEntity.Status.DELETED);
        assertEquals(1, agents.size());
        assertEquals(ModelConfigService.DEFAULT_MODEL, agents.get(0).getModelName());
        assertEquals(String.valueOf(migrated.getId()), agents.get(0).getModelConfigId());
    }

    @Test
    @DisplayName("迁移幂等：重复执行不再产生新配置")
    void migrationIsIdempotent() {
        legacyConfig();
        initializer.migrateLegacyModelConfigs();
        long afterFirst = modelConfigRepository.count();

        initializer.migrateLegacyModelConfigs();

        assertEquals(afterFirst, modelConfigRepository.count());
    }

    @Test
    @DisplayName("迁移：已有 agnes 配置时，遗留配置被停用且不重复创建")
    void disableOtherLegacyConfigs() {
        ModelConfigEntity agnes = new ModelConfigEntity();
        agnes.setName("Agnes 开放平台");
        agnes.setProvider(ModelConfigEntity.ProviderType.OPENAI_COMPATIBLE);
        agnes.setBaseUrl(ModelConfigService.DEFAULT_BASE_URL);
        agnes.setApiKeyRef("${AGNES_API_KEY}");
        agnes = modelConfigRepository.save(agnes);

        ModelConfigEntity volc = new ModelConfigEntity();
        volc.setName("火山引擎 CodingPlan");
        volc.setProvider(ModelConfigEntity.ProviderType.VOLCENGINE_CODING_PLAN);
        volc.setBaseUrl("https://ark.cn-beijing.volces.com/api/v3");
        volc.setEnabled(true);
        volc = modelConfigRepository.save(volc);

        initializer.migrateLegacyModelConfigs();

        ModelConfigEntity reloaded = modelConfigRepository.findById(volc.getId()).orElseThrow();
        assertFalse(reloaded.getEnabled(), "遗留配置应被停用");
        assertEquals(2, modelConfigRepository.count(), "不应新增配置");
        assertEquals(String.valueOf(agnes.getId()), String.valueOf(
                modelConfigRepository.findById(agnes.getId()).orElseThrow().getId()));
    }
}
