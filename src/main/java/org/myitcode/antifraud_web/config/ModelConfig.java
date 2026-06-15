package org.myitcode.antifraud_web.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "model") // 只读取 model 下的配置
public class ModelConfig {

    private Service service = new Service();
    private Api api = new Api();

    @Data
    public static class Service {
        private String url;
    }

    @Data
    public static class Api {
        private String predictPath;
        private String key;
        private int connectTimeout;
        private int readTimeout;
    }
}