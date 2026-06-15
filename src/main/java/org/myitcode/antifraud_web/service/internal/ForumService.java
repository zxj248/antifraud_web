package org.myitcode.antifraud_web.service.internal;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.dto.req.ForumCategoryRequest;
import org.myitcode.antifraud_web.dto.req.ForumReplyRequest;
import org.myitcode.antifraud_web.dto.req.ForumReportRequest;
import org.myitcode.antifraud_web.dto.req.ForumTopicRequest;
import org.myitcode.antifraud_web.dto.resp.ForumTopicDetailResponse;
import org.myitcode.antifraud_web.entity.ForumCategoryEntity;
import org.myitcode.antifraud_web.entity.ForumReplyEntity;
import org.myitcode.antifraud_web.entity.ForumReportEntity;
import org.myitcode.antifraud_web.entity.ForumTopicEntity;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.repository.ForumCategoryRepository;
import org.myitcode.antifraud_web.repository.ForumReplyRepository;
import org.myitcode.antifraud_web.repository.ForumReportRepository;
import org.myitcode.antifraud_web.repository.ForumTopicRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class ForumService {

    private final ForumCategoryRepository categoryRepository;
    private final ForumTopicRepository topicRepository;
    private final ForumReplyRepository replyRepository;
    private final ForumReportRepository reportRepository;

    public List<ForumCategoryEntity> publicCategories() {
        return categoryRepository.findByEnabledTrueOrderBySortOrderAscIdAsc();
    }

    public List<ForumCategoryEntity> adminCategories() {
        return categoryRepository.findAllByOrderBySortOrderAscIdAsc();
    }

    public ForumCategoryEntity createCategory(ForumCategoryRequest req) {
        validateCategory(req);
        return categoryRepository.save(ForumCategoryEntity.builder()
                .name(cleanPlain(req.getName(), 80))
                .description(cleanPlain(req.getDescription(), 1000))
                .sortOrder(req.getSortOrder())
                .enabled(req.getEnabled())
                .build());
    }

    public ForumCategoryEntity updateCategory(Long id, ForumCategoryRequest req) {
        validateCategory(req);
        ForumCategoryEntity entity = categoryRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "论坛分类不存在"));
        entity.setName(cleanPlain(req.getName(), 80));
        entity.setDescription(cleanPlain(req.getDescription(), 1000));
        entity.setSortOrder(req.getSortOrder() == null ? 0 : req.getSortOrder());
        entity.setEnabled(req.getEnabled() == null || req.getEnabled());
        return categoryRepository.save(entity);
    }

    public Page<ForumTopicEntity> publicTopics(Long categoryId, int page, int size) {
        return topicRepository.findPublished(categoryId, pageRequest(page, size));
    }

    @Transactional
    public ForumTopicDetailResponse topicDetail(Long id) {
        ForumTopicEntity topic = topicRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "帖子不存在"));
        if (!"PUBLISHED".equalsIgnoreCase(topic.getStatus())) {
            throw new BusinessException(BusinessException.NOT_FOUND, "帖子不存在或未公开");
        }
        topicRepository.incrementViewCount(id);
        topic.setViewCount(topic.getViewCount() == null ? 1L : topic.getViewCount() + 1);
        List<ForumReplyEntity> replies = replyRepository.findByTopicIdAndStatusOrderByCreateTimeAsc(id, "PUBLISHED");
        return ForumTopicDetailResponse.builder().topic(topic).replies(replies).build();
    }

    public ForumTopicEntity createTopic(ForumTopicRequest req, UserEntity user) {
        validateTopic(req);
        ForumCategoryEntity category = categoryRepository.findById(req.getCategoryId())
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "论坛分类不存在"));
        if (!Boolean.TRUE.equals(category.getEnabled())) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "该论坛分类已关闭");
        }
        ReviewPick review = reviewPick(req.getTitle() + "\n" + req.getContent());
        ForumTopicEntity topic = ForumTopicEntity.builder()
                .categoryId(category.getId())
                .userId(user.getUserId())
                .username(user.getUsername())
                .title(cleanPlain(req.getTitle(), 180))
                .content(cleanPlain(req.getContent(), 20000))
                .status(review.status())
                .reviewReason(review.reason())
                .build();
        return topicRepository.save(topic);
    }

    @Transactional
    public ForumReplyEntity createReply(Long topicId, ForumReplyRequest req, UserEntity user) {
        if (req == null || req.getContent() == null || req.getContent().isBlank()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "回复内容不能为空");
        }
        ForumTopicEntity topic = topicRepository.findById(topicId)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "帖子不存在"));
        if (!"PUBLISHED".equalsIgnoreCase(topic.getStatus())) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "帖子未公开，不能回复");
        }
        if (Boolean.TRUE.equals(topic.getLocked())) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "帖子已锁定，不能回复");
        }
        ReviewPick review = reviewPick(req.getContent());
        ForumReplyEntity reply = ForumReplyEntity.builder()
                .topicId(topicId)
                .userId(user.getUserId())
                .username(user.getUsername())
                .content(cleanPlain(req.getContent(), 12000))
                .status(review.status())
                .reviewReason(review.reason())
                .build();
        ForumReplyEntity saved = replyRepository.save(reply);
        if ("PUBLISHED".equals(saved.getStatus())) {
            topicRepository.adjustReplyCount(topicId, 1);
        }
        return saved;
    }

    public ForumReportEntity report(ForumReportRequest req, UserEntity user) {
        if (req == null || req.getTargetType() == null || req.getTargetId() == null) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "缺少举报对象");
        }
        String type = req.getTargetType().trim().toUpperCase(Locale.ROOT);
        if (!"TOPIC".equals(type) && !"REPLY".equals(type)) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "target_type 仅支持 TOPIC / REPLY");
        }
        return reportRepository.save(ForumReportEntity.builder()
                .targetType(type)
                .targetId(req.getTargetId())
                .reporterUserId(user.getUserId())
                .reason(cleanPlain(req.getReason(), 500))
                .status("PENDING")
                .build());
    }

    public Page<ForumTopicEntity> pendingTopics(int page, int size) {
        return topicRepository.findByStatusOrderByCreateTimeAsc("PENDING_REVIEW", pageRequest(page, size));
    }

    public Page<ForumReplyEntity> pendingReplies(int page, int size) {
        return replyRepository.findByStatusOrderByCreateTimeAsc("PENDING_REVIEW", pageRequest(page, size));
    }

    public Page<ForumReportEntity> pendingReports(int page, int size) {
        return reportRepository.findByStatusOrderByCreateTimeAsc("PENDING", pageRequest(page, size));
    }

    public ForumTopicEntity approveTopic(Long id) {
        ForumTopicEntity topic = topicRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "帖子不存在"));
        topic.setStatus("PUBLISHED");
        topic.setReviewReason(null);
        return topicRepository.save(topic);
    }

    public ForumTopicEntity hideTopic(Long id) {
        ForumTopicEntity topic = topicRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "帖子不存在"));
        topic.setStatus("HIDDEN");
        return topicRepository.save(topic);
    }

    @Transactional
    public ForumReplyEntity approveReply(Long id) {
        ForumReplyEntity reply = replyRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "回复不存在"));
        boolean wasPublished = "PUBLISHED".equalsIgnoreCase(reply.getStatus());
        reply.setStatus("PUBLISHED");
        reply.setReviewReason(null);
        ForumReplyEntity saved = replyRepository.save(reply);
        if (!wasPublished) {
            topicRepository.adjustReplyCount(saved.getTopicId(), 1);
        }
        return saved;
    }

    @Transactional
    public ForumReplyEntity hideReply(Long id) {
        ForumReplyEntity reply = replyRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "回复不存在"));
        boolean wasPublished = "PUBLISHED".equalsIgnoreCase(reply.getStatus());
        reply.setStatus("HIDDEN");
        ForumReplyEntity saved = replyRepository.save(reply);
        if (wasPublished) {
            topicRepository.adjustReplyCount(saved.getTopicId(), -1);
        }
        return saved;
    }

    private static void validateCategory(ForumCategoryRequest req) {
        if (req == null || req.getName() == null || req.getName().isBlank()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "分类名称不能为空");
        }
    }

    private static void validateTopic(ForumTopicRequest req) {
        if (req == null || req.getCategoryId() == null) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "缺少 category_id");
        }
        if (req.getTitle() == null || req.getTitle().isBlank()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "标题不能为空");
        }
        if (req.getContent() == null || req.getContent().isBlank()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "内容不能为空");
        }
    }

    private static ReviewPick reviewPick(String raw) {
        String s = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        String[] risky = {
                "http://", "https://", "二维码", "加微信", "私聊", "转账", "汇款", "银行卡",
                "验证码", "稳赚", "高收益", "投资群", "贷款", "刷单", "返利", "安全账户"
        };
        for (String word : risky) {
            if (s.contains(word.toLowerCase(Locale.ROOT))) {
                return new ReviewPick("PENDING_REVIEW", "命中论坛反诈初筛关键词：" + word);
            }
        }
        return new ReviewPick("PUBLISHED", null);
    }

    private static String cleanPlain(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (normalized.length() > maxLen) {
            normalized = normalized.substring(0, maxLen);
        }
        return HtmlUtils.htmlEscape(normalized);
    }

    private static PageRequest pageRequest(int page, int size) {
        return PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100));
    }

    private record ReviewPick(String status, String reason) {}
}
