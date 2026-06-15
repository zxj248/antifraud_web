package org.myitcode.antifraud_web.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.dto.req.FraudIntelReviewRequest;
import org.myitcode.antifraud_web.entity.FraudIntelItemEntity;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.service.internal.AdminAuthGuard;
import org.myitcode.antifraud_web.service.internal.FraudIntelAutomationService;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/rag/intel")
@RequiredArgsConstructor
public class FraudIntelController {

    private final FraudIntelAutomationService automationService;
    private final AdminAuthGuard adminAuthGuard;

    @PostMapping("/collect")
    public Result<Map<String, Object>> collectNow(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        UserEntity admin = adminAuthGuard.requireAdmin(authHeader);
        FraudIntelAutomationService.CollectionRunResult result = automationService.collectOnce();
        log.info("Admin {} triggered fraud intel collection: {}", admin.getUsername(), result);
        return Result.success(Map.of(
                "fetched", result.fetched(),
                "inserted", result.inserted(),
                "duplicates", result.duplicates(),
                "auto_pushed", result.autoPushed(),
                "pending_review", result.pendingReview(),
                "failed", result.failed()
        ));
    }

    @GetMapping("/items")
    public Result<Page<FraudIntelItemEntity>> list(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "status", required = false, defaultValue = "PENDING_REVIEW") String status,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "20") int size) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(automationService.list(status, page, size));
    }

    @PostMapping("/items/{id}/approve")
    public Result<FraudIntelItemEntity> approve(
            @PathVariable Long id,
            @RequestBody(required = false) FraudIntelReviewRequest req,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        UserEntity admin = adminAuthGuard.requireAdmin(authHeader);
        FraudIntelItemEntity item = automationService.approveAndPush(id, admin.getUserId(), req == null ? null : req.getNote());
        return Result.success(item);
    }

    @PostMapping("/items/{id}/reject")
    public Result<FraudIntelItemEntity> reject(
            @PathVariable Long id,
            @RequestBody(required = false) FraudIntelReviewRequest req,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        UserEntity admin = adminAuthGuard.requireAdmin(authHeader);
        FraudIntelItemEntity item = automationService.reject(id, admin.getUserId(), req == null ? null : req.getNote());
        return Result.success(item);
    }
}
