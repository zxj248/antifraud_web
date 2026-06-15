package org.myitcode.antifraud_web.service.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.IntegrationsConfig;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.HashMap;
import java.util.Map;

/**
 * 本地 TextCNN 初筛：调用 {@code E:\\antifraud\\cnn} 侧 serve.py 暴露的 HTTP 接口。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CnnPrescreenClient {

    private final IntegrationsConfig integrationsConfig;
    private final ObjectMapper objectMapper;
    private volatile RestTemplate cachedRestTemplate;

    public record CnnResult(boolean fraud, double score, String label) {}

    /**
     * @return null 表示跳过初筛（未启用/无 URL/调用失败），由上层继续走通用大模型研判等后续链路
     */
    public CnnResult screenOrNull(String text) {
        IntegrationsConfig.Cnn cfg = integrationsConfig.getCnn();
        if (cfg == null || !cfg.isEnabled()) {
            return null;
        }
        String base = cfg.getBaseUrl();
        if (base == null || base.isBlank()) {
            log.warn("【CNN】已启用但未配置 integrations.cnn.base-url");
            return null;
        }
        String url = UriComponentsBuilder.fromUriString(base.trim())
                .path("/predict")
                .build()
                .toUriString();

        String bodyText = text == null ? "" : text;
        if (bodyText.length() > 50_000) {
            bodyText = bodyText.substring(0, 50_000);
        }

        Map<String, Object> body = new HashMap<>(2);
        body.put("text", bodyText);
        body.put("threshold", cfg.getFraudThreshold());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

        try {
            RestTemplate rt = getRestTemplate(cfg);
            log.debug("【CNN】POST {} | textLen={}", url, bodyText.length());
            ResponseEntity<String> resp = rt.postForEntity(url, entity, String.class);
            if (!resp.getStatusCode().is2xxSuccessful() || resp.getBody() == null) {
                log.warn("【CNN】非 2xx 或空 body: {}", resp.getStatusCode());
                return null;
            }
            JsonNode n = objectMapper.readTree(resp.getBody());
            boolean fraud = n.path("fraud").asBoolean(false);
            double score = n.path("score").asDouble(0.0);
            String label = n.path("label").asText("");
            return new CnnResult(fraud, score, label);
        } catch (Exception e) {
            log.warn("【CNN】调用失败，将降级走后续研判链路（通用大模型等）: {}", e.toString());
            return null;
        }
    }

    private RestTemplate getRestTemplate(IntegrationsConfig.Cnn cfg) {
        RestTemplate rt = cachedRestTemplate;
        if (rt == null) {
            synchronized (this) {
                rt = cachedRestTemplate;
                if (rt == null) {
                    rt = buildRestTemplate(cfg);
                    cachedRestTemplate = rt;
                }
            }
        }
        return rt;
    }

    private static RestTemplate buildRestTemplate(IntegrationsConfig.Cnn cfg) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Math.max(500, cfg.getConnectTimeoutMs()));
        f.setReadTimeout(Math.max(500, cfg.getReadTimeoutMs()));
        return new RestTemplate(f);
    }
}
