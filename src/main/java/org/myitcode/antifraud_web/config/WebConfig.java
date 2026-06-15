package org.myitcode.antifraud_web.config;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.interceptor.AuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Paths;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    @Value("${app.cors.allowed-origin-patterns:*}")
    private String[] allowedOriginPatterns;

    @Value("${app.upload.base-dir:uploads}")
    private String uploadBaseDir;

    @Value("${app.upload.public-prefix:/uploads}")
    private String uploadPublicPrefix;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/auth/register",

                        "/api/antifraud/analyze",
                        "/api/antifraud/mobile/analyze",
                        "/api/antifraud/analyze/mobile",
                        "/api/antifraud/info",
                        "/api/antifraud/health",

                        "/api/site/**",
                        "/api/forum/**",

                        "/error",
                        "/favicon.ico",

                        "/swagger-ui/**",
                        "/v3/api-docs/**",
                        "/swagger-resources/**",
                        "/webjars/**"
                )
                .order(1);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String publicPrefix = normalizePublicPrefix(uploadPublicPrefix);
        String location = withTrailingSlash(Paths.get(uploadBaseDir).toAbsolutePath().normalize().toUri().toString());
        registry.addResourceHandler(publicPrefix + "/**")
                .addResourceLocations(location);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOriginPatterns(allowedOriginPatterns)
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("Authorization");
    }

    private static String normalizePublicPrefix(String raw) {
        String prefix = raw == null || raw.isBlank() ? "/uploads" : raw.trim();
        if (!prefix.startsWith("/")) {
            prefix = "/" + prefix;
        }
        while (prefix.endsWith("/") && prefix.length() > 1) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }
        return prefix;
    }

    private static String withTrailingSlash(String raw) {
        return raw.endsWith("/") ? raw : raw + "/";
    }
}
