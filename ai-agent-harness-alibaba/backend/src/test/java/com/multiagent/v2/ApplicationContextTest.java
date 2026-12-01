package com.multiagent.v2;

import com.multiagent.v2.entity.AgentEntity;
import com.multiagent.v2.entity.ModelConfigEntity;
import com.multiagent.v2.repository.AgentRepository;
import com.multiagent.v2.repository.ModelConfigRepository;
import com.multiagent.v2.service.ModelConfigService;
import com.multiagent.v2.service.cost.CostTrackingService;
import com.multiagent.v2.service.trace.AgentTraceRecorder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上下文启动验证：确认新增的 Bean、配置绑定、DataInitializer 迁移在干净库上都能走通。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:ctx_test;DB_CLOSE_DELAY=-1",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "skills.enabled=false"
        })
class ApplicationContextTest {

    @Autowired
    private AgentTraceRecorder traceRecorder;

    @Autowired
    private CostTrackingService costTrackingService;

    @Autowired
    private ModelConfigRepository modelConfigRepository;

    @Autowired
    private AgentRepository agentRepository;

    @Test
    @DisplayName("上下文装配：追踪器与成本服务可用")
    void enhancedBeansPresent() {
        assertNotNull(traceRecorder);
        assertTrue(traceRecorder.isEnabled());
        assertNotNull(costTrackingService);
    }

    @Test
    @DisplayName("模型统一口径：默认配置指向 agnes-3.0-flash")
    void defaultModelConfigIsAgnes() {
        List<ModelConfigEntity> configs = modelConfigRepository.findByStatusNot(
                com.multiagent.v2.common.entity.BaseEntity.Status.DELETED);
        assertFalse(configs.isEmpty(), "应存在模型配置");

        ModelConfigEntity agnes = configs.stream()
                .filter(c -> ModelConfigService.DEFAULT_MODEL.equals(defaultModelOf(c)))
                .findFirst()
                .orElse(null);
        assertNotNull(agnes, "应存在指向 " + ModelConfigService.DEFAULT_MODEL + " 的配置");
        assertEquals(ModelConfigEntity.ProviderType.OPENAI_COMPATIBLE, agnes.getProvider());
        assertTrue(agnes.getBaseUrl().contains("agnes-ai.com"));
        // 密钥只走环境变量，不落库
        assertTrue(agnes.getApiKeyRef() == null || agnes.getApiKeyRef().startsWith("${"));
    }

    @Test
    @DisplayName("智能体：默认智能体全部指向统一模型")
    void agentsUseUnifiedModel() {
        List<AgentEntity> agents = agentRepository.findByStatusNot(
                com.multiagent.v2.common.entity.BaseEntity.Status.DELETED);
        assertFalse(agents.isEmpty());
        for (AgentEntity agent : agents) {
            assertEquals(ModelConfigService.DEFAULT_MODEL, agent.getModelName(), agent.getName());
        }
    }

    private String defaultModelOf(ModelConfigEntity config) {
        String params = config.getParameters();
        if (params == null) {
            return null;
        }
        int idx = params.indexOf("default_model");
        if (idx < 0) {
            return null;
        }
        int colon = params.indexOf(':', idx);
        int start = params.indexOf('"', colon + 1);
        int end = start < 0 ? -1 : params.indexOf('"', start + 1);
        return start < 0 || end < 0 ? null : params.substring(start + 1, end);
    }
}
