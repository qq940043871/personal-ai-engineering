package com.openclaw.harness.config;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import com.openclaw.harness.provider.BaseProvider;
import com.openclaw.harness.provider.ProviderFactory;

/**
 * Harness 配置（Python 版 config/config.yaml 的 Java 对应物）。
 *
 * <p>支持两种来源：</p>
 * <ul>
 *   <li>Spring 配置文件 application.yml 的 {@code harness.*} 段（Web 模式）</li>
 *   <li>classpath/config.yaml 风格的独立配置文件（CLI 模式，与 Python 版一致）</li>
 * </ul>
 */
@Configuration
@ConfigurationProperties(prefix = "harness")
public class HarnessProperties {

    /** 默认 Provider 名（doubao / claude / openai / qwen / deepseek / spark / volcengine_plan） */
    private String defaultProvider = "doubao";
    /** Provider 配置表：name → {type, api_key, model, base_url, ...} */
    private Map<String, Map<String, Object>> providers = new HashMap<>();
    /** 独立 YAML 配置文件路径（优先于 providers 表） */
    private String configFile;
    /** 工作目录 */
    private String workspace = ".";
    /** Agent 配置 */
    private Agent agent = new Agent();

    /** 从 YAML 文件加载 Provider（config.yaml 口径，密钥可用 ${ENV} 引用）。 */
    public BaseProvider resolveProvider() {
        if (configFile != null && !configFile.isEmpty()) {
            try {
                return ProviderFactory.loadFromYaml(Paths.get(configFile).toAbsolutePath().toString(),
                        defaultProvider);
            } catch (IOException e) {
                throw new IllegalStateException("加载配置文件失败: " + configFile, e);
            }
        }
        Map<String, Object> providerConfig = providers.get(defaultProvider);
        if (providerConfig == null) {
            throw new IllegalStateException("配置中没有 provider: " + defaultProvider
                    + "（harness.providers 或 harness.configFile）");
        }
        // 展开 ${ENV} 占位符（与 Python 版 load_provider_from_config 一致）
        expandEnv(providerConfig);
        normalizeKeys(providerConfig);

        Map<String, Object> config = new HashMap<>();
        config.put("default_provider", defaultProvider);
        Map<String, Map<String, Object>> providersView = new HashMap<>();
        providersView.put(defaultProvider, providerConfig);
        config.put("providers", providersView);
        return ProviderFactory.loadFromConfig(config, defaultProvider);
    }

    /** 把 ${VAR} 展开为环境变量值（与 Python 版口径一致）。 */
    private static void expandEnv(Map<String, Object> map) {
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (entry.getValue() instanceof String) {
                String value = (String) entry.getValue();
                if (value.startsWith("${") && value.endsWith("}")) {
                    String envValue = System.getenv(value.substring(2, value.length() - 1));
                    entry.setValue(envValue == null ? "" : envValue);
                }
            }
        }
    }

    /** Spring 宽松绑定保留连字符（api-key），这里归一化为 Python 版口径的 api_key。 */
    private static void normalizeKeys(Map<String, Object> map) {
        for (Map.Entry<String, Object> entry : new java.util.ArrayList<>(map.entrySet())) {
            String key = entry.getKey().replace('-', '_');
            if (!key.equals(entry.getKey())) {
                map.put(key, entry.getValue());
                map.remove(entry.getKey());
            }
        }
    }

    // ── getter / setter ───────────────────────────────────────

    public String getDefaultProvider() {
        return defaultProvider;
    }

    public void setDefaultProvider(String defaultProvider) {
        this.defaultProvider = defaultProvider;
    }

    public Map<String, Map<String, Object>> getProviders() {
        return providers;
    }

    public void setProviders(Map<String, Map<String, Object>> providers) {
        this.providers = providers == null ? new HashMap<>() : providers;
    }

    public String getConfigFile() {
        return configFile;
    }

    public void setConfigFile(String configFile) {
        this.configFile = configFile;
    }

    public String getWorkspace() {
        return workspace;
    }

    public void setWorkspace(String workspace) {
        this.workspace = workspace;
    }

    public Agent getAgent() {
        return agent;
    }

    public void setAgent(Agent agent) {
        this.agent = agent == null ? new Agent() : agent;
    }

    /** Agent 行为参数（max_turns / max_tokens_per_turn / token_budget）。 */
    public static class Agent {
        private int maxTurns = 50;
        private int maxTokensPerTurn = 8192;
        private Long tokenBudget;

        public int getMaxTurns() {
            return maxTurns;
        }

        public void setMaxTurns(int maxTurns) {
            this.maxTurns = maxTurns;
        }

        public int getMaxTokensPerTurn() {
            return maxTokensPerTurn;
        }

        public void setMaxTokensPerTurn(int maxTokensPerTurn) {
            this.maxTokensPerTurn = maxTokensPerTurn;
        }

        public Long getTokenBudget() {
            return tokenBudget;
        }

        public void setTokenBudget(Long tokenBudget) {
            this.tokenBudget = tokenBudget;
        }
    }
}
