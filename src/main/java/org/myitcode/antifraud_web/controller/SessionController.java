package org.myitcode.antifraud_web.controller;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.dto.resp.SessionSummaryResponse;
import org.myitcode.antifraud_web.dto.state.SessionState;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.service.api.AuthService;
import org.myitcode.antifraud_web.service.internal.SessionContextService;
import org.myitcode.antifraud_web.repository.UserRepository;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 【控制层】会话管理接口
 * 专门用于查询会话详情和列表，增加了严格的用户权限校验
 */
@RestController
@RequestMapping("/api/session")
@RequiredArgsConstructor // ✅ 使用 Lombok 自动生成构造器
public class SessionController {

    private final SessionContextService sessionContextService;
    private final AuthService authService;
    private final UserRepository userRepository;

    /**
     * 查询当前用户的会话列表
     * 根据 Token 自动识别用户，只返回该用户名下的会话
     */
    @GetMapping("/list")
    public Result<List<String>> listUserSessions(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {

        String currentUserId = getCurrentUserId(authHeader);
        List<String> userSessions = sessionContextService.listActiveSessionIdsForUser(currentUserId);
        return Result.success(userSessions);
    }

    /**
     * 查询当前用户的会话摘要列表（用于前端列表展示“会话大致内容”）
     */
    @GetMapping("/list-summary")
    public Result<List<SessionSummaryResponse>> listUserSessionSummaries(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        String currentUserId = getCurrentUserId(authHeader);
        List<SessionSummaryResponse> items = sessionContextService.listSessionSummariesForUser(currentUserId);
        return Result.success(items);
    }

    /**
     * 查询特定会话的详细信息
     * 增加了越权访问校验
     */
    @GetMapping("/detail/{sessionId}")
    public Result<SessionState> getSessionDetail(
            @PathVariable String sessionId,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {

        String currentUserId = getCurrentUserId(authHeader);
        SessionState state = sessionContextService.getSessionDetail(sessionId, currentUserId);

        if (state == null) {
            throw new BusinessException(404, "会话不存在或您无权访问该会话");
        }
        return Result.success(state);
    }

    // ======================[ 辅助方法 ]=======================
    /**
     * 从 Token 中提取 userId
     */
    private String getCurrentUserId(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            throw new BusinessException(401, "未提供有效的身份验证令牌");
        }
        String token = authHeader.substring(7);
        try {
            String username = authService.getUsernameFromToken(token);
            return userRepository.findByUsername(username)
                    .map(UserEntity::getUserId)
                    .orElseThrow(() -> new BusinessException(404, "用户不存在"));
        } catch (Exception e) {
            throw new BusinessException(401, "身份验证失败: " + e.getMessage());
        }
    }
}