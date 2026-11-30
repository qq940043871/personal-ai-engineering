package com.openclaw.harness.provider;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.yaml.snakeyaml.Yaml;

/**
 * Provider 工厂 + YAML 配置加载（Python 版 harness/provider/factory.py）。
 *
 * <p>一行切换模型：{@code createProvider("doubao", apiKey, model)}；
 * 也可以从 config.yaml 加载（{@link #loadFromYaml}）。</p>
 */
public final class ProviderFactory {

    private ProviderFactory() {
    }

    /** 创建 Provider；provider_type ∈ claude / openai / doubao / qwen / deepseek / spark / volcengine_plan ... */
    public static BaseProvider createProvider(String providerType, Map<String, Object> kwargs) {
        if (kwargs == null) {
            kwargs = new HashMap<>();
        }
        String apiKey = str(kwargs.get("api_key"));
        String model = str(kwargs.get("model"));
        switch (providerType == null ? "" : providerType) {
            case "claude":
                return new ClaudeProvider(apiKey, model,
                        str(kwargs.get("base_url")),
                        Boolean.TRUE.equals(kwargs.get("thinking_enabled")),
                        intOr(kwargs.get("thinking_budget_tokens"), 10000));
            case "openai":
            case "openai_compat":
                return new OpenAiCompatProvider(apiKey, model, str(kwargs.get("base_url")));
            case "doubao":
                return OpenAiCompatProvider.doubao(apiKey, model);
            case "qwen":
                return OpenAiCompatProvider.qwen(apiKey, model);
            case "deepseek":
                return OpenAiCompatProvider.deepseek(apiKey, model);
            case "spark":
                return OpenAiCompatProvider.spark(apiKey, model, str(kwargs.get("base_url")));
            case "volcengine_plan":
            case "volcengine-plan":
            case "volcengine_coding":
                return OpenAiCompatProvider.volcenginePlan(apiKey, model);
            default:
                throw new IllegalArgumentException("未知 Provider 类型: " + providerType
                        + "。可用: claude, openai, doubao, qwen, deepseek, spark, volcengine_plan");
        }
    }

    /**
     * 从 YAML 配置加载 Provider。
     *
     * <pre>
     * default_provider: doubao
     * providers:
     *   doubao:
     *     type: doubao
     *     api_key: "${DOUBAO_API_KEY}"   # ${VAR} 展开为环境变量
     *     model: doubao-pro-32k
     * </pre>
     */
    public static BaseProvider loadFromYaml(String configPath, String providerName) throws IOException {
        Map<String, Object> config;
        try (InputStream in = new FileInputStream(configPath)) {
            config = new Yaml().load(in);
        }
        return loadFromConfig(config, providerName);
    }

    @SuppressWarnings("unchecked")
    public static BaseProvider loadFromConfig(Map<String, Object> config, String providerName) {
        String defaults = str(config.get("default_provider"));
        String name = providerName == null || providerName.isEmpty() ? defaults : providerName;
        if (name == null || name.isEmpty()) {
            name = "claude";
        }
        Map<String, Object> providers = (Map<String, Object>) config.get("providers");
        if (providers == null || !providers.containsKey(name)) {
            throw new IllegalArgumentException("配置中没有 provider: " + name);
        }
        Map<String, Object> providerConfig = new LinkedHashMap<>(
                (Map<String, Object>) providers.get(name));

        // 展开环境变量 ${VAR}
        for (Map.Entry<String, Object> entry : providerConfig.entrySet()) {
            if (entry.getValue() instanceof String) {
                String value = (String) entry.getValue();
                if (value.startsWith("${") && value.endsWith("}")) {
                    String envVar = value.substring(2, value.length() - 1);
                    String envValue = System.getenv(envVar);
                    entry.setValue(envValue == null ? "" : envValue);
                }
            }
        }

        String providerType = str(providerConfig.remove("type"));
        if (providerType == null || providerType.isEmpty()) {
            providerType = name;
        }

        // 只保留各 Provider 允许的参数（与 Python 版 allowed_keys 一致）
        providerConfig.keySet().retainAll(allowedKeys(providerType));
        return createProvider(providerType, providerConfig);
    }

    private static java.util.Set<String> allowedKeys(String providerType) {
        java.util.Set<String> common = new java.util.HashSet<>();
        common.add("api_key");
        common.add("model");
        common.add("timeout");
        common.add("max_retries");
        switch (providerType == null ? "" : providerType) {
            case "claude":
                common.add("thinking_enabled");
                common.add("thinking_budget_tokens");
                common.add("max_tokens");
                break;
            case "deepseek":
            case "openai":
            case "spark":
                common.add("base_url");
                break;
            default:
                break;
        }
        return common;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static int intOr(Object o, int fallback) {
        if (o instanceof Number) {
            return ((Number) o).intValue();
        }
        try {
            return o == null ? fallback : Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
