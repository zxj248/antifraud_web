package org.myitcode.antifraud_web.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.dto.req.LoginRequest;
import org.myitcode.antifraud_web.dto.req.RegisterRequest;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.repository.UserRepository;
import org.myitcode.antifraud_web.security.JwtUtil;
import org.myitcode.antifraud_web.service.api.AuthService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 认证服务实现类
 * 实现了用户注册、登录以及 Token 解析功能
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String register(RegisterRequest request) {
        // 1. 用户名查重
        if (userRepository.existsByUsername(request.getUsername())) {
            throw new BusinessException(400, "用户名已存在");
        }

        // 2. 密码加密
        String encodedPassword = passwordEncoder.encode(request.getPassword());
        String userId = UUID.randomUUID().toString().replace("-", "");
        LocalDateTime now = LocalDateTime.now();

        // 3. 构建用户（全部正常赋值，无类型错误）
        UserEntity user = UserEntity.builder()
                .userId(userId)
                .username(request.getUsername())
                .password(encodedPassword)
                .realName(request.getRealName())
                .phone(request.getPhone())
                .guardianPhone(request.getGuardianPhone())
                .role("USER")
                .riskLevel("LOW")
                .totalRiskScore(0.0)
                .scoreGreed(getDefaultScore(request.getScoreGreed()))
                .scoreFear(getDefaultScore(request.getScoreFear()))
                .scoreVanity(getDefaultScore(request.getScoreVanity()))
                .scoreLoneliness(getDefaultScore(request.getScoreLoneliness()))
                .scoreCredulity(getDefaultScore(request.getScoreCredulity()))
                .createTime(now)
                .updateTime(now)
                .lastActiveTime(now)
                .build();

        // ====================== 【关键修复】用回 JPA 自带 save，绝对不报错 ======================
        userRepository.save(user);

        log.info("✅ 注册成功，用户：{}，返回消息：注册成功", request.getUsername());
        return "注册成功";
    }
    private Double getDefaultScore(Number score) {
        return score == null ? 0.0 : score.doubleValue();
    }
    public Map<String, String> login(LoginRequest request) {
        // 这里必须查全量用户，用于密码校验，无法避免
        UserEntity userEntity = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new BusinessException(401, "用户名或密码错误"));

        if (!passwordEncoder.matches(request.getPassword(), userEntity.getPassword())) {
            throw new BusinessException(401, "用户名或密码错误");
        }

        String token = jwtUtil.generateToken(userEntity.getUsername(), userEntity.getUserId());

        Map<String, String> data = new HashMap<>();
        data.put("token", token);
        data.put("userId", userEntity.getUserId());
        data.put("username", userEntity.getUsername());

        return data;
    }

    @Override
    public String getUsernameFromToken(String token) {
        return jwtUtil.getUsernameFromToken(token);
    }

    @Override
    public String getUserIdFromToken(String token) {
        return jwtUtil.getUserIdFromToken(token);
    }

    @Override
    public UserEntity findUserByUsername(String username) {
        return userRepository.findByUsername(username).orElse(null);
    }

}
