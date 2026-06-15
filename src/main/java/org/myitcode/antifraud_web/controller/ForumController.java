package org.myitcode.antifraud_web.controller;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.dto.req.ForumReplyRequest;
import org.myitcode.antifraud_web.dto.req.ForumReportRequest;
import org.myitcode.antifraud_web.dto.req.ForumTopicRequest;
import org.myitcode.antifraud_web.dto.resp.ForumTopicDetailResponse;
import org.myitcode.antifraud_web.entity.ForumCategoryEntity;
import org.myitcode.antifraud_web.entity.ForumReplyEntity;
import org.myitcode.antifraud_web.entity.ForumReportEntity;
import org.myitcode.antifraud_web.entity.ForumTopicEntity;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.service.internal.AdminAuthGuard;
import org.myitcode.antifraud_web.service.internal.ForumService;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/forum")
@RequiredArgsConstructor
public class ForumController {

    private final ForumService forumService;
    private final AdminAuthGuard authGuard;

    @GetMapping("/categories")
    public Result<List<ForumCategoryEntity>> categories() {
        return Result.success(forumService.publicCategories());
    }

    @GetMapping("/topics")
    public Result<Page<ForumTopicEntity>> topics(
            @RequestParam(value = "categoryId", required = false) Long categoryId,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "20") int size) {
        return Result.success(forumService.publicTopics(categoryId, page, size));
    }

    @GetMapping("/topics/{id}")
    public Result<ForumTopicDetailResponse> topicDetail(@PathVariable Long id) {
        return Result.success(forumService.topicDetail(id));
    }

    @PostMapping("/topics")
    public Result<ForumTopicEntity> createTopic(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody ForumTopicRequest req) {
        UserEntity user = authGuard.requireUser(authHeader);
        return Result.success(forumService.createTopic(req, user));
    }

    @PostMapping("/topics/{id}/replies")
    public Result<ForumReplyEntity> createReply(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id,
            @RequestBody ForumReplyRequest req) {
        UserEntity user = authGuard.requireUser(authHeader);
        return Result.success(forumService.createReply(id, req, user));
    }

    @PostMapping("/reports")
    public Result<ForumReportEntity> report(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody ForumReportRequest req) {
        UserEntity user = authGuard.requireUser(authHeader);
        return Result.success(forumService.report(req, user));
    }
}
