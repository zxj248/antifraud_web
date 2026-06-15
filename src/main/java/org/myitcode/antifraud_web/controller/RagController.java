package org.myitcode.antifraud_web.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.dto.req.RagCaseUpdateRequest;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.repository.UserRepository;
import org.myitcode.antifraud_web.service.RagService;
import org.myitcode.antifraud_web.service.api.AuthService;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@RestController
@RequestMapping("/api/rag")
@RequiredArgsConstructor
public class RagController {

    private final RagService ragService;
    private final AuthService authService;
    private final UserRepository userRepository;

    /**
     * 前端显式触发：推送“要入库的案例”到 Python RAG 服务（入库/向量化在 Python 侧完成）。
     * <p>不再在 /api/antifraud/analyze 每次自动推送。</p>
     */
    @PostMapping("/update-case")
    public Result<Map<String, Object>> updateCase(
            @RequestBody RagCaseUpdateRequest req,
            @RequestHeader(value = "Authorization", required = false) String authHeader
    ) {
        try {
            // ✅ 仅管理员允许更新 RAG，避免普通用户污染向量库
            if (authHeader == null || !authHeader.startsWith("Bearer ")) {
                return Result.error(401, "未登录（缺少 Authorization Bearer Token）");
            }
            String token = authHeader.substring(7);
            String username = authService.getUsernameFromToken(token);
            if (username == null || username.isBlank()) {
                return Result.error(401, "Token 无效或已过期");
            }
            Optional<UserEntity> userOpt = userRepository.findByUsername(username);
            if (userOpt.isEmpty()) {
                return Result.error(401, "用户不存在或已被删除");
            }
            UserEntity operator = userOpt.get();
            String role = operator.getRole() == null ? "" : operator.getRole().trim();
            if (!"ADMIN".equalsIgnoreCase(role)) {
                return Result.error(403, "无权限：仅管理员可更新 RAG 案例库");
            }

            if (req == null) {
                return Result.error(400, "请求体不能为空");
            }
            // 统一使用管理员账号对应的业务 userId 作为更新的 user_id，防止前端伪造 userId
            req.setUserId(operator.getUserId());
            if (req.getCurrentQuery() == null || req.getCurrentQuery().isBlank()) {
                return Result.error(400, "缺少 current_query");
            }
            if (req.getCurrentResponse() == null || req.getCurrentResponse().isBlank()) {
                return Result.error(400, "缺少 current_response");
            }

            Map<String, Object> newData = new HashMap<>();
            newData.put("current_query", req.getCurrentQuery());
            newData.put("current_response", req.getCurrentResponse());
            if (req.getRiskScore() != null) newData.put("risk_score", req.getRiskScore());
            if (req.getSessionId() != null && !req.getSessionId().isBlank()) newData.put("session_id", req.getSessionId());
            if (req.getRiskLevel() != null && !req.getRiskLevel().isBlank()) newData.put("risk_level", req.getRiskLevel());
            if (req.getNextAction() != null && !req.getNextAction().isBlank()) newData.put("next_action", req.getNextAction());
            if (req.getSourceType() != null && !req.getSourceType().isBlank()) newData.put("source_type", req.getSourceType());

            String respBody = ragService.pushCaseUpdate(req.getUserId(), List.of(newData));

            Map<String, Object> out = new HashMap<>();
            out.put("updated", true);
            out.put("rag_response", respBody);
            return Result.success(out);
        } catch (Exception e) {
            log.error("RAG 案例更新失败", e);
            return Result.error(500, "RAG 案例更新失败: " + e.getMessage());
        }
    }
}

