package org.myitcode.antifraud_web.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@Slf4j
@Configuration
public class RestTemplateConfig {

    // ✅ 修改：将 key 从 llm.api 改为 model.api，以匹配 application.yml
    @Value("${model.api.connect-timeout:5000}")
    private int connectTimeout;

    // ✅ 修改：将 key 从 llm.api 改为 model.api，默认值改为 30000 以匹配配置
    @Value("${model.api.read-timeout:30000}")
    private int readTimeout;

    @Bean
    @Primary
    public RestTemplate restTemplate() {
        return buildRestTemplate("default", connectTimeout, readTimeout);
    }

    @Bean("modelRestTemplate")
    public RestTemplate modelRestTemplate() {
        return buildRestTemplate("model", connectTimeout, readTimeout);
    }

    @Bean("recognitionRestTemplate")
    public RestTemplate recognitionRestTemplate() {
        return buildRestTemplate("recognition", connectTimeout, readTimeout);
    }

    @Bean("deepfakeRestTemplate")
    public RestTemplate deepfakeRestTemplate() {
        return buildRestTemplate("deepfake", connectTimeout, readTimeout);
    }

    private RestTemplate buildRestTemplate(String name, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);

        log.info("RestTemplate[{}] 初始化完成 | 连接超时: {}ms, 读取超时: {}ms", name, connectTimeoutMs, readTimeoutMs);

        return new RestTemplate(factory);
    }
}
