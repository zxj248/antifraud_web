package org.myitcode.antifraud_web.controller;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.dto.req.NewsArticleRequest;
import org.myitcode.antifraud_web.dto.req.SiteBannerRequest;
import org.myitcode.antifraud_web.entity.NewsArticleEntity;
import org.myitcode.antifraud_web.entity.SiteBannerEntity;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.service.internal.AdminAuthGuard;
import org.myitcode.antifraud_web.service.internal.SiteContentService;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.DeleteMapping;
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
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminSiteContentController {

    private final AdminAuthGuard adminAuthGuard;
    private final SiteContentService siteContentService;

    @GetMapping("/site/banners")
    public Result<List<SiteBannerEntity>> listBanners(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "position", required = false) String position) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.adminBanners(position));
    }

    @PostMapping("/site/banners")
    public Result<SiteBannerEntity> createBanner(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody SiteBannerRequest req) {
        UserEntity admin = adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.createBanner(req, admin.getUserId()));
    }

    @PutMapping("/site/banners/{id}")
    public Result<SiteBannerEntity> updateBanner(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id,
            @RequestBody SiteBannerRequest req) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.updateBanner(id, req));
    }

    @DeleteMapping("/site/banners/{id}")
    public Result<Map<String, Object>> deleteBanner(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id) {
        adminAuthGuard.requireAdmin(authHeader);
        siteContentService.deleteBanner(id);
        return Result.success(Map.of("deleted", true));
    }

    @GetMapping("/news")
    public Result<Page<NewsArticleEntity>> listNews(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "status", required = false, defaultValue = "ALL") String status,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "20") int size) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.adminNews(status, page, size));
    }

    @PostMapping("/news")
    public Result<NewsArticleEntity> createNews(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody NewsArticleRequest req) {
        UserEntity admin = adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.createNews(req, admin.getUserId()));
    }

    @PutMapping("/news/{id}")
    public Result<NewsArticleEntity> updateNews(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id,
            @RequestBody NewsArticleRequest req) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.updateNews(id, req));
    }

    @PostMapping("/news/{id}/publish")
    public Result<NewsArticleEntity> publishNews(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.publishNews(id));
    }

    @PostMapping("/news/{id}/archive")
    public Result<NewsArticleEntity> archiveNews(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long id) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.archiveNews(id));
    }

    @PostMapping("/news/from-intel/{intelId}")
    public Result<NewsArticleEntity> publishNewsFromIntel(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long intelId) {
        UserEntity admin = adminAuthGuard.requireAdmin(authHeader);
        return Result.success(siteContentService.publishNewsFromIntel(intelId, admin.getUserId()));
    }
}
