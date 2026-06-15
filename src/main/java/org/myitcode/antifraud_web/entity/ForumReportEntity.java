package org.myitcode.antifraud_web.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "forum_report",
        indexes = {
                @Index(name = "idx_forum_report_status", columnList = "status"),
                @Index(name = "idx_forum_report_target", columnList = "target_type,target_id")
        }
)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForumReportEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "target_type", length = 20)
    private String targetType;

    @Column(name = "target_id")
    private Long targetId;

    @Column(name = "reporter_user_id", length = 64)
    private String reporterUserId;

    @Column(length = 500)
    private String reason;

    @Column(length = 32)
    private String status;

    @Column(name = "create_time", updatable = false)
    private LocalDateTime createTime;

    @PrePersist
    public void prePersist() {
        if (createTime == null) createTime = LocalDateTime.now();
        if (status == null || status.isBlank()) status = "PENDING";
    }
}
