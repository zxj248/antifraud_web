package org.myitcode.antifraud_web.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "news_article",
        indexes = {
                @Index(name = "idx_news_status_publish", columnList = "status,publish_time"),
                @Index(name = "idx_news_category", columnList = "category"),
                @Index(name = "idx_news_pinned", columnList = "pinned")
        }
)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NewsArticleEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 220, nullable = false)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Lob
    @Column(columnDefinition = "MEDIUMTEXT")
    private String content;

    @Column(name = "cover_image_url", length = 1024)
    private String coverImageUrl;

    @Column(length = 60)
    private String category;

    @Column(name = "source_name", length = 120)
    private String sourceName;

    @Column(name = "source_url", length = 1024)
    private String sourceUrl;

    @Column(name = "tags_json", columnDefinition = "TEXT")
    private String tagsJson;

    @Column(length = 32)
    private String status;

    private Boolean pinned;

    @Column(name = "view_count")
    private Long viewCount;

    @Column(name = "publish_time")
    private LocalDateTime publishTime;

    @Column(name = "create_by", length = 64)
    private String createBy;

    @Column(name = "create_time", updatable = false)
    private LocalDateTime createTime;

    @Column(name = "update_time")
    private LocalDateTime updateTime;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createTime == null) {
            createTime = now;
        }
        if (updateTime == null) {
            updateTime = now;
        }
        if (status == null || status.isBlank()) {
            status = "DRAFT";
        }
        if (pinned == null) {
            pinned = false;
        }
        if (viewCount == null) {
            viewCount = 0L;
        }
        if (category == null || category.isBlank()) {
            category = "反诈动态";
        }
    }

    @PreUpdate
    public void preUpdate() {
        updateTime = LocalDateTime.now();
    }
}
