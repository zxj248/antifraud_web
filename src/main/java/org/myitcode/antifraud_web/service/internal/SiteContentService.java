package org.myitcode.antifraud_web.service.internal;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.dto.req.NewsArticleRequest;
import org.myitcode.antifraud_web.dto.req.SiteBannerRequest;
import org.myitcode.antifraud_web.entity.FraudIntelItemEntity;
import org.myitcode.antifraud_web.entity.NewsArticleEntity;
import org.myitcode.antifraud_web.entity.SiteBannerEntity;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.repository.FraudIntelItemRepository;
import org.myitcode.antifraud_web.repository.NewsArticleRepository;
import org.myitcode.antifraud_web.repository.SiteBannerRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SiteContentService {

    private final SiteBannerRepository bannerRepository;
    private final NewsArticleRepository newsRepository;
    private final FraudIntelItemRepository fraudIntelItemRepository;

    public List<SiteBannerEntity> activeBanners(String position) {
        String p = position == null || position.isBlank() ? null : position.trim();
        return bannerRepository.findActive(p, LocalDateTime.now());
    }

    public List<SiteBannerEntity> adminBanners(String position) {
        if (position == null || position.isBlank()) {
            return bannerRepository.findAllByOrderBySortOrderAscIdDesc();
        }
        return bannerRepository.findByPositionOrderBySortOrderAscIdDesc(position.trim());
    }

    public SiteBannerEntity createBanner(SiteBannerRequest req, String operatorUserId) {
        validateBanner(req);
        SiteBannerEntity entity = SiteBannerEntity.builder()
                .title(req.getTitle().trim())
                .imageUrl(req.getImageUrl().trim())
                .linkUrl(blankToNull(req.getLinkUrl()))
                .position(defaultString(req.getPosition(), "HOME_TOP"))
                .sortOrder(req.getSortOrder())
                .enabled(req.getEnabled())
                .startTime(req.getStartTime())
                .endTime(req.getEndTime())
                .createBy(operatorUserId)
                .build();
        return bannerRepository.save(entity);
    }

    public SiteBannerEntity updateBanner(Long id, SiteBannerRequest req) {
        validateBanner(req);
        SiteBannerEntity entity = bannerRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "轮播图不存在"));
        entity.setTitle(req.getTitle().trim());
        entity.setImageUrl(req.getImageUrl().trim());
        entity.setLinkUrl(blankToNull(req.getLinkUrl()));
        entity.setPosition(defaultString(req.getPosition(), "HOME_TOP"));
        entity.setSortOrder(req.getSortOrder() == null ? 0 : req.getSortOrder());
        entity.setEnabled(req.getEnabled() == null || req.getEnabled());
        entity.setStartTime(req.getStartTime());
        entity.setEndTime(req.getEndTime());
        return bannerRepository.save(entity);
    }

    public void deleteBanner(Long id) {
        if (!bannerRepository.existsById(id)) {
            throw new BusinessException(BusinessException.NOT_FOUND, "轮播图不存在");
        }
        bannerRepository.deleteById(id);
    }

    public Page<NewsArticleEntity> publishedNews(String category, int page, int size) {
        return newsRepository.findPublished(category == null ? null : category.trim(), pageRequest(page, size));
    }

    @Transactional
    public NewsArticleEntity getPublishedNews(Long id) {
        NewsArticleEntity entity = newsRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "新闻不存在"));
        if (!"PUBLISHED".equalsIgnoreCase(entity.getStatus())) {
            throw new BusinessException(BusinessException.NOT_FOUND, "新闻不存在或未发布");
        }
        newsRepository.incrementViewCount(id);
        entity.setViewCount(entity.getViewCount() == null ? 1L : entity.getViewCount() + 1);
        return entity;
    }

    public Page<NewsArticleEntity> adminNews(String status, int page, int size) {
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) {
            return newsRepository.findAllByOrderByCreateTimeDesc(pageRequest(page, size));
        }
        return newsRepository.findByStatusOrderByPublishTimeDescIdDesc(status.trim().toUpperCase(), pageRequest(page, size));
    }

    public NewsArticleEntity createNews(NewsArticleRequest req, String operatorUserId) {
        validateNews(req);
        NewsArticleEntity entity = NewsArticleEntity.builder()
                .title(req.getTitle().trim())
                .summary(blankToNull(req.getSummary()))
                .content(req.getContent().trim())
                .coverImageUrl(blankToNull(req.getCoverImageUrl()))
                .category(defaultString(req.getCategory(), "反诈动态"))
                .sourceName(blankToNull(req.getSourceName()))
                .sourceUrl(blankToNull(req.getSourceUrl()))
                .tagsJson(blankToNull(req.getTagsJson()))
                .pinned(req.getPinned())
                .status("DRAFT")
                .createBy(operatorUserId)
                .build();
        return newsRepository.save(entity);
    }

    public NewsArticleEntity updateNews(Long id, NewsArticleRequest req) {
        validateNews(req);
        NewsArticleEntity entity = newsRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "新闻不存在"));
        entity.setTitle(req.getTitle().trim());
        entity.setSummary(blankToNull(req.getSummary()));
        entity.setContent(req.getContent().trim());
        entity.setCoverImageUrl(blankToNull(req.getCoverImageUrl()));
        entity.setCategory(defaultString(req.getCategory(), "反诈动态"));
        entity.setSourceName(blankToNull(req.getSourceName()));
        entity.setSourceUrl(blankToNull(req.getSourceUrl()));
        entity.setTagsJson(blankToNull(req.getTagsJson()));
        entity.setPinned(req.getPinned() != null && req.getPinned());
        return newsRepository.save(entity);
    }

    public NewsArticleEntity publishNews(Long id) {
        NewsArticleEntity entity = newsRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "新闻不存在"));
        entity.setStatus("PUBLISHED");
        entity.setPublishTime(LocalDateTime.now());
        return newsRepository.save(entity);
    }

    public NewsArticleEntity archiveNews(Long id) {
        NewsArticleEntity entity = newsRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "新闻不存在"));
        entity.setStatus("ARCHIVED");
        return newsRepository.save(entity);
    }

    public NewsArticleEntity publishNewsFromIntel(Long intelId, String operatorUserId) {
        FraudIntelItemEntity intel = fraudIntelItemRepository.findById(intelId)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "采集情报不存在"));
        NewsArticleEntity entity = NewsArticleEntity.builder()
                .title(defaultString(intel.getTitle(), "反诈情报更新"))
                .summary(blankToNull(intel.getSummary()))
                .content(buildIntelNewsContent(intel))
                .category("案例警示")
                .sourceName(blankToNull(intel.getSourceName()))
                .sourceUrl(blankToNull(intel.getSourceUrl()))
                .tagsJson(blankToNull(intel.getTagsJson()))
                .status("PUBLISHED")
                .publishTime(LocalDateTime.now())
                .createBy(operatorUserId)
                .pinned(false)
                .build();
        return newsRepository.save(entity);
    }

    private static void validateBanner(SiteBannerRequest req) {
        if (req == null) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "请求体不能为空");
        }
        if (req.getTitle() == null || req.getTitle().isBlank()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "缺少 title");
        }
        if (req.getImageUrl() == null || req.getImageUrl().isBlank()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "缺少 image_url");
        }
    }

    private static void validateNews(NewsArticleRequest req) {
        if (req == null) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "请求体不能为空");
        }
        if (req.getTitle() == null || req.getTitle().isBlank()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "缺少 title");
        }
        if (req.getContent() == null || req.getContent().isBlank()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "缺少 content");
        }
    }

    private static PageRequest pageRequest(int page, int size) {
        return PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String defaultString(String s, String def) {
        return s == null || s.isBlank() ? def : s.trim();
    }

    private static String buildIntelNewsContent(FraudIntelItemEntity intel) {
        StringBuilder sb = new StringBuilder();
        if (intel.getSummary() != null && !intel.getSummary().isBlank()) {
            sb.append(intel.getSummary().trim()).append("\n\n");
        }
        if (intel.getFraudType() != null && !intel.getFraudType().isBlank()) {
            sb.append("诈骗类型：").append(intel.getFraudType().trim()).append("\n");
        }
        if (intel.getIndicatorsJson() != null && !intel.getIndicatorsJson().isBlank()) {
            sb.append("风险指标：").append(intel.getIndicatorsJson().trim()).append("\n");
        }
        if (intel.getSourceUrl() != null && !intel.getSourceUrl().isBlank()) {
            sb.append("来源：").append(intel.getSourceUrl().trim()).append("\n");
        }
        if (sb.length() == 0 && intel.getContent() != null) {
            sb.append(intel.getContent().trim());
        }
        return sb.toString().trim();
    }
}
