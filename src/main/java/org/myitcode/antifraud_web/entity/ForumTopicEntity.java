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
        name = "forum_topic",
        indexes = {
                @Index(name = "idx_forum_topic_category_status", columnList = "category_id,status"),
                @Index(name = "idx_forum_topic_status_time", columnList = "status,create_time")
        }
)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForumTopicEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "category_id")
    private Long categoryId;

    @Column(name = "user_id", length = 64)
    private String userId;

    @Column(name = "username", length = 80)
    private String username;

    @Column(length = 180, nullable = false)
    private String title;

    @Lob
    @Column(columnDefinition = "MEDIUMTEXT")
    private String content;

    @Column(length = 32)
    private String status;

    @Column(name = "review_reason", columnDefinition = "TEXT")
    private String reviewReason;

    @Column(name = "view_count")
    private Long viewCount;

    @Column(name = "reply_count")
    private Long replyCount;

    private Boolean pinned;

    private Boolean locked;

    @Column(name = "create_time", updatable = false)
    private LocalDateTime createTime;

    @Column(name = "update_time")
    private LocalDateTime updateTime;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createTime == null) createTime = now;
        if (updateTime == null) updateTime = now;
        if (status == null || status.isBlank()) status = "PUBLISHED";
        if (viewCount == null) viewCount = 0L;
        if (replyCount == null) replyCount = 0L;
        if (pinned == null) pinned = false;
        if (locked == null) locked = false;
    }

    @PreUpdate
    public void preUpdate() {
        updateTime = LocalDateTime.now();
    }
}
