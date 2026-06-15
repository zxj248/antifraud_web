package org.myitcode.antifraud_web.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * 用户月度行为画像快照（行为基线），用于跨月对比与潜伏型诈骗趋势检测。
 */
@Entity
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "user_profile_snapshot",
        uniqueConstraints = @UniqueConstraint(name = "uk_snapshot_user_month", columnNames = {"user_id", "snapshot_month"}),
        indexes = @Index(name = "idx_snapshot_user", columnList = "user_id"))
public class UserProfileSnapshotEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    /** 格式 yyyy-MM，如 2026-04 */
    @Column(name = "snapshot_month", nullable = false, length = 7)
    private String snapshotMonth;

    @Column(name = "top_keywords", columnDefinition = "TEXT")
    private String topKeywordsJson;

    @Column(name = "trusted_contacts", columnDefinition = "TEXT")
    private String trustedContactsJson;

    @Column(name = "frequent_sites", columnDefinition = "TEXT")
    private String frequentSitesJson;

    @Column(name = "behavior_summary", columnDefinition = "TEXT")
    private String behaviorSummary;

    /** 该月行为摘要的向量，用于与当前月/当前输入做语义偏离度计算 */
    @Column(name = "baseline_embedding_json", columnDefinition = "TEXT")
    private String baselineEmbeddingJson;

    @Column(name = "generated_at")
    private LocalDateTime generatedAt;
}
