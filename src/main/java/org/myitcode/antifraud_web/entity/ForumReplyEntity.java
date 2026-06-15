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
        name = "forum_reply",
        indexes = {
                @Index(name = "idx_forum_reply_topic_status", columnList = "topic_id,status"),
                @Index(name = "idx_forum_reply_status_time", columnList = "status,create_time")
        }
)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForumReplyEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "topic_id")
    private Long topicId;

    @Column(name = "user_id", length = 64)
    private String userId;

    @Column(name = "username", length = 80)
    private String username;

    @Lob
    @Column(columnDefinition = "MEDIUMTEXT")
    private String content;

    @Column(length = 32)
    private String status;

    @Column(name = "review_reason", columnDefinition = "TEXT")
    private String reviewReason;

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
    }

    @PreUpdate
    public void preUpdate() {
        updateTime = LocalDateTime.now();
    }
}
