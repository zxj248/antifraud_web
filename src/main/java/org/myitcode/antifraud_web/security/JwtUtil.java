package org.myitcode.antifraud_web.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.security.Key;
import java.util.Date;

@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private Long expiration;

    private Key key;

    // 在 Bean 初始化后生成 Key，避免静态方法中使用 @Value 注入为空的问题
    @PostConstruct
    public void init() {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("缺少配置：jwt.secret");
        }
        if (secret.length() < 32) {
            throw new IllegalStateException("jwt.secret 长度不足 32 字符，无法安全签名 HS256");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes());
    }

    /**
     * 生成 Token
     * @param username 用户名
     * @param userId   用户ID (修改为 String 类型以匹配 UUID)
     * @return Token 字符串
     */
    public String generateToken(String username, String userId) { // 修改参数类型为 String
        return Jwts.builder()
                .setSubject(username)
                .claim("userId", userId) // 存入 String 类型的 userId
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(key) // 使用 parserBuilder 替代 parser
                .compact();
    }

    /**
     * 解析 Token
     * @param token Token 字符串
     * @return Claims
     */
    public Claims parseToken(String token) {
        try {
            // 使用 parserBuilder 替代 parser (新版 API)
            return Jwts.parserBuilder()
                    .setSigningKey(key) // 设置签名密钥
                    .build() // 构建 Parser
                    .parseClaimsJws(token) // 解析 Token
                    .getBody(); // 获取 Payload
        } catch (ExpiredJwtException | UnsupportedJwtException | MalformedJwtException |
                 SignatureException | IllegalArgumentException e) {
            // Token 格式错误、签名错误等
            return null;
        }
    }

    /**
     * 从 Token 中提取用户名
     */
    public String getUsernameFromToken(String token) {
        Claims claims = parseToken(token);
        return claims != null ? claims.getSubject() : null;
    }

    /**
     * 从 Token 中提取用户ID
     */
    public String getUserIdFromToken(String token) { // 返回类型改为 String
        Claims claims = parseToken(token);
        if (claims != null) {
            Object userId = claims.get("userId");
            return userId != null ? userId.toString() : null;
        }
        return null;
    }

    /**
     * 验证 Token 是否有效
     */
    public boolean validateToken(String token) {
        final String username = getUsernameFromToken(token);
        final String userId = getUserIdFromToken(token);
        // 检查 Token 是否过期
        return username != null && userId != null;
    }
}
