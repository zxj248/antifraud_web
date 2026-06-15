package org.myitcode.antifraud_web.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.myitcode.antifraud_web.security.JwtUtil;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

// ✅ 关键点 1：必须实现 HandlerInterceptor 接口
@Component // ✅ 关键点 2：必须加 @Component 让 Spring 扫描到
public class AuthInterceptor implements HandlerInterceptor {

    private final JwtUtil jwtUtil;

    // 构造器注入 JwtUtil
    public AuthInterceptor(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        // 放行 CORS 预检请求，否则浏览器会在真正的 POST/GET 之前就被拦截
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        // 这里写你的鉴权逻辑
        // 1. 获取 Header 中的 Token
        String token = request.getHeader("Authorization");

        // 2. 验证 Token (示例逻辑)
        if (token != null && token.startsWith("Bearer ")) {
            String actualToken = token.substring(7);
            if (jwtUtil.validateToken(actualToken)) {
                return true; // 放行
            }
        }

        // 3. 验证失败，返回 401
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":401,\"message\":\"未授权或 Token 无效\",\"data\":null,\"success\":false}");
        return false;
    }
}
