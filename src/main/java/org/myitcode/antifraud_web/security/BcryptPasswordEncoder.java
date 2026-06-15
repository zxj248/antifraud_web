package org.myitcode.antifraud_web.security;

import org.mindrot.jbcrypt.BCrypt;
import org.springframework.stereotype.Component;

/**
 * BCrypt 密码加密工具类
 * 解决与 Spring Security 默认 PasswordEncoder 的命名冲突
 */
@Component("bcryptPasswordEncoder") // 指定 Bean 名称，防止歧义
public class BcryptPasswordEncoder {

    // 加密强度
    private static final int STRENGTH = 12; // 建议从10提升至12，增加破解难度

    /**
     * 对原始密码进行加密
     */
    public String encode(String rawPassword) {
        return BCrypt.hashpw(rawPassword, BCrypt.gensalt(STRENGTH));
    }

    /**
     * 验证原始密码与数据库中存储的加密密码是否匹配
     */
    public boolean matches(String rawPassword, String encodedPassword) {
        // BCrypt.checkpw 会自动处理盐值比对
        return BCrypt.checkpw(rawPassword, encodedPassword);
    }
}