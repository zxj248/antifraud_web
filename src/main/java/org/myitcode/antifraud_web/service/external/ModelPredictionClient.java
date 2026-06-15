package org.myitcode.antifraud_web.service.external;

import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.ModelConfig;
import org.myitcode.antifraud_web.util.SensitiveDataMasker;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

/**
 * 调用<strong>通用大模型</strong>最终研判接口（与 ETL 中 ASR 转写、OCR、CNN 初筛区分）。
 * 请求体与 Python 侧约定对齐：仅 {@code user_input} 字段；具体 URL 路径由 {@code model.api.predict-path} 配置
 * （远端若仍命名为 {@code /atf/predict} 仅为路由历史，不代表「ATF=话术模型」）。
 */
@Slf4j
@Service
public class ModelPredictionClient {
    private final RestTemplate restTemplate;
    private final ModelConfig modelConfig;

    public ModelPredictionClient(
            @Qualifier("modelRestTemplate") RestTemplate restTemplate,
            ModelConfig modelConfig) {
        this.restTemplate = restTemplate;
        this.modelConfig = modelConfig;
    }

    public String callPredictService(Map<String, Object> payload) {
        String baseUrl = modelConfig.getService().getUrl();
        String predictPath = modelConfig.getApi().getPredictPath();
        String apiKey = modelConfig.getApi().getKey();

        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("缺少配置：model.service.url");
        }
        if (predictPath == null || predictPath.isBlank()) {
            throw new IllegalStateException("缺少配置：model.api.predict-path");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("缺少配置：model.api.key（请设置环境变量 MODEL_API_KEY）");
        }

        String url = UriComponentsBuilder.fromUriString(baseUrl)
                .path(predictPath)
                .build()
                .toUriString();

        Object raw = payload == null ? null : payload.get("finalInputText");
        String userInputStr = raw == null ? "" : String.valueOf(raw);
        Map<String, Object> requestBody = Map.of("user_input", userInputStr);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey);
        headers.set("X-API-KEY", apiKey);
        headers.set("api-key", apiKey);

        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

        try {
            log.info("📡 调用大模型预测接口: {} | body_keys=[user_input] | user_input_len={} | user_input_preview={}",
                    url,
                    userInputStr.length(),
                    SensitiveDataMasker.preview(userInputStr, 160));
            ResponseEntity<String> resp = restTemplate.postForEntity(url, entity, String.class);
            if (!resp.getStatusCode().is2xxSuccessful()) {
                throw new IllegalStateException("大模型接口返回非 2xx: " + resp.getStatusCode());
            }
            String body = resp.getBody() == null ? "" : resp.getBody();
            int max = 480;
            log.info("🧠 大模型原始响应(截断{}): {}", max, SensitiveDataMasker.preview(body, max));
            return body;
        } catch (Exception e) {
            log.error("❌ 调用大模型预测接口失败: {}", url, e);
            throw e;
        }
    }
}
