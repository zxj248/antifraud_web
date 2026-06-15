package org.myitcode.antifraud_web.controller;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.entity.NewsArticleEntity;
import org.myitcode.antifraud_web.entity.SiteBannerEntity;
import org.myitcode.antifraud_web.service.internal.SiteContentService;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/site")
@RequiredArgsConstructor
public class SiteContentController {

    private final SiteContentService siteContentService;

    @GetMapping("/banners")
    public Result<List<SiteBannerEntity>> banners(
            @RequestParam(value = "position", required = false) String position) {
        return Result.success(siteContentService.activeBanners(position));
    }

    @GetMapping("/news")
    public Result<Page<NewsArticleEntity>> news(
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "10") int size) {
        return Result.success(siteContentService.publishedNews(category, page, size));
    }

    @GetMapping("/news/{id}")
    public Result<NewsArticleEntity> newsDetail(@PathVariable Long id) {
        return Result.success(siteContentService.getPublishedNews(id));
    }
}
