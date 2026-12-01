package com.multiagent.v2.service;

import cn.hutool.core.bean.BeanUtil;
import com.multiagent.v2.common.entity.BaseEntity;
import com.multiagent.v2.common.result.PageResult;
import com.multiagent.v2.dto.ModelConfigDTO;
import com.multiagent.v2.entity.ModelConfigEntity;
import com.multiagent.v2.repository.ModelConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class ModelConfigService {

    private final ModelConfigRepository modelConfigRepository;

    public PageResult<ModelConfigEntity> list(int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<ModelConfigEntity> result = modelConfigRepository.findByStatusNot(BaseEntity.Status.DELETED, pageRequest);
        return new PageResult<>(result.getContent(), result.getTotalElements(), page, size);
    }

    public ModelConfigEntity getById(Long id) {
        return modelConfigRepository.findById(id)
                .filter(m -> m.getStatus() != BaseEntity.Status.DELETED)
                .orElseThrow(() -> new RuntimeException("模型配置不存在: " + id));
    }

    @Transactional
    public ModelConfigEntity create(ModelConfigDTO dto) {
        ModelConfigEntity entity = new ModelConfigEntity();
        BeanUtil.copyProperties(dto, entity, "provider");
        entity.setProvider(ModelConfigEntity.ProviderType.valueOf(dto.getProvider()));
        return modelConfigRepository.save(entity);
    }

    @Transactional
    public ModelConfigEntity update(Long id, ModelConfigDTO dto) {
        ModelConfigEntity entity = getById(id);
        BeanUtil.copyProperties(dto, entity, "id", "createdAt", "createdBy", "status");
        if (dto.getProvider() != null) {
            entity.setProvider(ModelConfigEntity.ProviderType.valueOf(dto.getProvider()));
        }
        return modelConfigRepository.save(entity);
    }

    @Transactional
    public void delete(Long id) {
        ModelConfigEntity entity = getById(id);
        entity.setStatus(BaseEntity.Status.DELETED);
        modelConfigRepository.save(entity);
    }

    @Transactional
    public void toggleEnabled(Long id) {
        ModelConfigEntity entity = getById(id);
        entity.setEnabled(!entity.getEnabled());
        modelConfigRepository.save(entity);
    }

    /** 统一口径：与 ownrag-java 一致，生成走 agnes-3.0-flash（OpenAI 兼容） */
    public static final String DEFAULT_BASE_URL = "https://apihub.agnes-ai.com";
    public static final String DEFAULT_MODEL = "agnes-3.0-flash";

    @Transactional
    public void initDefaultConfigs() {
        if (modelConfigRepository.count() > 0) return;

        ModelConfigEntity agnes = new ModelConfigEntity();
        agnes.setName("Agnes 开放平台");
        agnes.setDescription("agnes-3.0-flash（与 ownrag-java 同一口径，OpenAI 兼容）");
        agnes.setProvider(ModelConfigEntity.ProviderType.OPENAI_COMPATIBLE);
        // 不带 /v1：Spring AI 会自行拼接 /v1/chat/completions
        agnes.setBaseUrl(DEFAULT_BASE_URL);
        // 密钥只走环境变量 / .env，不落配置文件
        agnes.setApiKeyRef("${AGNES_API_KEY}");
        agnes.setParameters("{\"default_model\":\"" + DEFAULT_MODEL + "\",\"models\":[\"" + DEFAULT_MODEL + "\"]}");
        agnes.setRateLimitConfig("{\"requests_per_minute\":60,\"tokens_per_minute\":200000}");
        modelConfigRepository.save(agnes);

        log.info("Initialized default model config: {} @ {}", DEFAULT_MODEL, DEFAULT_BASE_URL);
    }
}
