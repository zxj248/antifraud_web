package org.myitcode.antifraud_web.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.IntegrationsConfig;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class RagService {

    private final RestTemplate restTemplate; // 假设你已经有 RestTemplate Bean
    private final IntegrationsConfig integrationsConfig;

    // 实际调用 Python 服务的 /rag/update 接口
    public void triggerRagUpdate() {
        String pythonServiceUrl = integrationsConfig.getRag().getUpdateUrl();

        try {
            log.info("开始触发 RAG 知识库重载...");
            Map<String, String> request = new HashMap<>();
            request.put("action", "reload");

            // 发送 POST 请求
            ResponseEntity<String> response = restTemplate.postForEntity(pythonServiceUrl, request, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                log.info("RAG 重载成功: {}", response.getBody());
            } else {
                log.error("RAG 重载失败: {}", response.getStatusCode());
            }
        } catch (Exception e) {
            log.error("调用 RAG 更新接口异常", e);
        }
    }

    /**
     * 由前端显式触发：推送一条（或一组）案例到 Python RAG 服务进行增量更新/学习。
     * <p>注意：本方法不做用户授权校验；Controller 侧应确保 userId 来源可信（如 Token 注入）。</p>
     */
    public String pushCaseUpdate(String userId, List<Map<String, Object>> newData) {
        String pythonServiceUrl = integrationsConfig.getRag().getUpdateUrl();
        if (pythonServiceUrl == null || pythonServiceUrl.isBlank()) {
            throw new IllegalStateException("缺少配置：integrations.rag.update-url");
        }
        Map<String, Object> payload = new HashMap<>();
        payload.put("user_id", userId);
        payload.put("new_data", newData);
        ResponseEntity<String> response = restTemplate.postForEntity(pythonServiceUrl, payload, String.class);
        if (!response.getStatusCode().is2xxSuccessful()) {
            throw new IllegalStateException("RAG 更新失败: " + response.getStatusCode());
        }
        return response.getBody();
    }
}