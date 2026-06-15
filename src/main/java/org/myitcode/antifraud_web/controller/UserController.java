package org.myitcode.antifraud_web.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.dto.req.LoginRequest;
import org.myitcode.antifraud_web.dto.req.RegisterRequest;
import org.myitcode.antifraud_web.dto.resp.LongTermMemoryItemResponse;
import org.myitcode.antifraud_web.dto.resp.LongTermMemoryListResponse;
import org.myitcode.antifraud_web.dto.resp.SecurityReportResponse;
import org.myitcode.antifraud_web.dto.resp.UserProfileResponse;
import org.myitcode.antifraud_web.entity.LongTermMemoryEntity;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.repository.LongTermMemoryRepository;
import org.myitcode.antifraud_web.service.api.AuthService;
import org.myitcode.antifraud_web.service.api.GuardianService;
import org.myitcode.antifraud_web.service.api.SecurityReportService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

/**
 * 用户认证与画像控制器。
 * <p>安全报告、监护人一键通报的请求/响应示例见 {@code docs/frontend-api-contract.md}。
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
public class UserController {

    private final AuthService authService;
    private final LongTermMemoryRepository longTermMemoryRepository;
    private final SecurityReportService securityReportService;
    private final GuardianService guardianService;

    @PostMapping("/register")
    public Result<String> register(@Valid @RequestBody RegisterRequest request) {
        String msg = authService.register(request);
        return Result.success(msg);
    }

    @PostMapping("/login")
    public Result<Map<String, String>> login(@Valid @RequestBody LoginRequest request) {
        Map<String, String> data = authService.login(request);
        return Result.success(data);
    }

    // ======================[ 新增：用户画像查询接口 ]=======================
    @GetMapping("/profile")
    public Result<UserProfileResponse> getUserProfile(
            @RequestHeader("Authorization") String authHeader) {

        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith("Bearer ")) {
            return Result.error(401, "未授权或 Token 格式错误");
        }

        String token = authHeader.substring(7);
        String username;
        try {
            username = authService.getUsernameFromToken(token);
        } catch (Exception e) {
            log.warn("Token 解析失败: ", e);
            return Result.error(401, "Token 无效");
        }

        if (username == null) {
            return Result.error(401, "未授权或 Token 无效");
        }

        UserEntity user = authService.findUserByUsername(username);
        if (user == null) {
            return Result.error(404, "用户不存在");
        }

        UserProfileResponse profile = buildUserProfileResponse(user);
        return Result.success(profile);
    }

    /**
     * 分页查询当前登录用户的长期记忆（用于画像页时间轴、演示大屏）。
     */
    @GetMapping("/long-term-memories")
    public Result<LongTermMemoryListResponse> listLongTermMemories(
            @RequestHeader("Authorization") String authHeader,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith("Bearer ")) {
            return Result.error(401, "未授权或 Token 格式错误");
        }
        String token = authHeader.substring(7);
        String userId = authService.getUserIdFromToken(token);
        if (!StringUtils.hasText(userId)) {
            return Result.error(401, "Token 无效或缺少 userId");
        }

        int safeSize = Math.min(50, Math.max(1, size));
        int safePage = Math.max(0, page);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by("eventTimestamp").descending());
        Page<LongTermMemoryEntity> slice = longTermMemoryRepository.findByUserIdOrderByEventTimestampDesc(userId, pageable);

        LongTermMemoryListResponse body = LongTermMemoryListResponse.builder()
                .items(slice.getContent().stream().map(this::toMemoryItem).toList())
                .totalElements(slice.getTotalElements())
                .page(slice.getNumber())
                .size(slice.getSize())
                .totalPages(slice.getTotalPages())
                .build();
        return Result.success(body);
    }

    /**
     * 《安全监测报告》JSON：汇总画像、近期研判日志、长期记忆与防御建议，供前端做可视化报告（赛题③）。
     */
    @GetMapping("/security-report")
    public Result<SecurityReportResponse> getSecurityReport(
            @RequestHeader("Authorization") String authHeader) {

        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith("Bearer ")) {
            return Result.error(401, "未授权或 Token 格式错误");
        }
        String token = authHeader.substring(7);
        String username;
        try {
            username = authService.getUsernameFromToken(token);
        } catch (Exception e) {
            log.warn("Token 解析失败: ", e);
            return Result.error(401, "Token 无效");
        }
        if (username == null) {
            return Result.error(401, "未授权或 Token 无效");
        }
        UserEntity user = authService.findUserByUsername(username);
        if (user == null) {
            return Result.error(404, "用户不存在");
        }
        return Result.success(securityReportService.buildReport(user));
    }

    /**
     * 用户主动「一键通报」监护人（不依赖本次研判），与赛题「即时互联 / 远程干预」演示对齐。
     * 请求体可选：{@code risk_level}（默认 HIGH）、{@code reason}（默认简短说明）。
     */
    @PostMapping("/guardian/notify")
    public Result<Map<String, Object>> guardianOneClickNotify(
            @RequestHeader("Authorization") String authHeader,
            @RequestBody(required = false) Map<String, String> body) {

        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith("Bearer ")) {
            return Result.error(401, "未授权或 Token 格式错误");
        }
        String token = authHeader.substring(7);
        String userId = authService.getUserIdFromToken(token);
        if (!StringUtils.hasText(userId) || "ANONYMOUS".equalsIgnoreCase(userId)) {
            return Result.error(401, "Token 无效或未绑定用户");
        }
        String risk = (body != null && StringUtils.hasText(body.get("risk_level")))
                ? body.get("risk_level").trim()
                : "HIGH";
        String reason = (body != null && StringUtils.hasText(body.get("reason")))
                ? body.get("reason").trim()
                : "用户主动发起一键安全通报，请监护人协助核实。";
        boolean ok = guardianService.triggerAlert(userId, risk, reason);
        Map<String, Object> data = new HashMap<>();
        data.put("guardian_notified", ok);
        data.put("risk_level", risk);
        data.put("reason", reason);
        return Result.success(data);
    }

    // ======================[ 辅助方法：构建画像响应 ]=======================
    private UserProfileResponse buildUserProfileResponse(UserEntity user) {
        long memoryCount = 0L;
        if (user.getUserId() != null && !user.getUserId().isBlank()) {
            memoryCount = longTermMemoryRepository.countByUserId(user.getUserId());
        }
        return UserProfileResponse.builder()
                // --- 基础信息 ---
                .userId(user.getUserId())
                .username(user.getUsername())
                .realName(user.getRealName())
                .phone(user.getPhone())
                .guardianPhone(user.getGuardianPhone())
                // --- 风险画像核心数据 ---
                .riskLevel(user.getRiskLevel())
                .totalRiskScore(user.getTotalRiskScore())
                .scoreGreed(user.getScoreGreed())
                .scoreFear(user.getScoreFear())
                .scoreVanity(user.getScoreVanity())
                .scoreLoneliness(user.getScoreLoneliness())
                .scoreCredulity(user.getScoreCredulity())
                // --- 时间戳 ---
                .lastActiveTime(user.getLastActiveTime())
                .lastRiskTime(user.getLastRiskTime())
                .updateTime(user.getUpdateTime())
                .createTime(user.getCreateTime())
                .longTermMemoryCount(memoryCount)
                .build();
    }

    private LongTermMemoryItemResponse toMemoryItem(LongTermMemoryEntity e) {
        return LongTermMemoryItemResponse.builder()
                .id(e.getId())
                .eventType(e.getEventType())
                .summary(e.getSummary())
                .impactScore(e.getImpactScore())
                .eventTimestamp(e.getEventTimestamp())
                .deviceId(e.getDeviceId())
                .build();
    }
}
