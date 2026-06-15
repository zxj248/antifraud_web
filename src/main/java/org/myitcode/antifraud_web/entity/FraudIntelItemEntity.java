package org.myitcode.antifraud_web.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "fraud_intel_item",
        uniqueConstraints = @UniqueConstraint(name = "uk_fraud_intel_dedup_hash", columnNames = "dedup_hash"),
        indexes = {
                @Index(name = "idx_fraud_intel_status", columnList = "review_status"),
                @Index(name = "idx_fraud_intel_source", columnList = "source_name"),
                @Index(name = "idx_fraud_intel_fetched_at", columnList = "fetched_at")
        }
)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FraudIntelItemEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source_name", length = 120)
    private String sourceName;

    @Column(name = "source_type", length = 40)
    private String sourceType;

    @Column(name = "source_url", length = 1024)
    private String sourceUrl;

    @Column(name = "canonical_url", length = 1024)
    private String canonicalUrl;

    @Column(name = "title", length = 512)
    private String title;

    @Column(name = "content", columnDefinition = "MEDIUMTEXT")
    private String content;

    @Column(name = "summary", columnDefinition = "TEXT")
    private String summary;

    @Column(name = "fraud_type", length = 80)
    private String fraudType;

    @Column(name = "tags_json", columnDefinition = "TEXT")
    private String tagsJson;

    @Column(name = "indicators_json", columnDefinition = "TEXT")
    private String indicatorsJson;

    @Column(name = "source_trust_score")
    private Double sourceTrustScore;

    @Column(name = "quality_score")
    private Double qualityScore;

    @Column(name = "impact_score")
    private Double impactScore;

    @Column(name = "review_status", length = 32)
    private String reviewStatus;

    @Column(name = "rag_pushed")
    private Boolean ragPushed;

    @Column(name = "rag_response", columnDefinition = "TEXT")
    private String ragResponse;

    @Column(name = "dedup_hash", length = 64, nullable = false)
    private String dedupHash;

    @Column(name = "auto_decision_reason", columnDefinition = "TEXT")
    private String autoDecisionReason;

    @Column(name = "reviewer_id", length = 64)
    private String reviewerId;

    @Column(name = "review_note", columnDefinition = "TEXT")
    private String reviewNote;

    @Column(name = "fetched_at")
    private LocalDateTime fetchedAt;

    @Column(name = "processed_at")
    private LocalDateTime processedAt;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (fetchedAt == null) {
            fetchedAt = now;
        }
        if (processedAt == null) {
            processedAt = now;
        }
        if (ragPushed == null) {
            ragPushed = false;
        }
    }
}
