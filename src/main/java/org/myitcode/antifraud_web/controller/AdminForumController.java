package org.myitcode.antifraud_web.controller;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.dto.req.ForumCategoryRequest;
import org.myitcode.antifraud_web.entity.ForumCategoryEntity;
import org.myitcode.antifraud_web.entity.ForumReplyEntity;
import org.myitcode.antifraud_web.entity.ForumReportEntity;
import org.myitcode.antifraud_web.entity.ForumTopicEntity;
import org.myitcode.antifraud_web.service.internal.AdminAuthGuard;
import org.myitcode.antifraud_web.service.internal.ForumService;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/forum")
@RequiredArgsConstructor
public class AdminForumController {

    private final AdminAuthGuard adminAuthGuard;
    private final ForumService forumService;

    @GetMapping("/categories")
    public Result<List<ForumCategoryEntity>> categories(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.adminCategories());
    }

    @PostMapping("/categories")
    public Result<ForumCategoryEntity> createCategory(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody ForumCategoryRequest req) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.createCategory(req));
    }

    @PutMapping("/categories/{id}")
    public Result<ForumCategoryEntity> updateCategory(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id,
            @RequestBody ForumCategoryRequest req) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.updateCategory(id, req));
    }

    @GetMapping("/review/topics")
    public Result<Page<ForumTopicEntity>> pendingTopics(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "20") int size) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.pendingTopics(page, size));
    }

    @GetMapping("/review/replies")
    public Result<Page<ForumReplyEntity>> pendingReplies(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "20") int size) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.pendingReplies(page, size));
    }

    @GetMapping("/reports")
    public Result<Page<ForumReportEntity>> pendingReports(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "20") int size) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.pendingReports(page, size));
    }

    @PostMapping("/topics/{id}/approve")
    public Result<ForumTopicEntity> approveTopic(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.approveTopic(id));
    }

    @PostMapping("/topics/{id}/hide")
    public Result<ForumTopicEntity> hideTopic(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.hideTopic(id));
    }

    @PostMapping("/replies/{id}/approve")
    public Result<ForumReplyEntity> approveReply(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.approveReply(id));
    }

    @PostMapping("/replies/{id}/hide")
    public Result<ForumReplyEntity> hideReply(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(forumService.hideReply(id));
    }
}
