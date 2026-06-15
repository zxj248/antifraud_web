package org.myitcode.antifraud_web.entity;

import cn.hutool.core.util.IdUtil;
import lombok.*;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "users")
public class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false, length = 50)
    private String username;

    @Column(nullable = false)
    private String password;

    @Column(length = 20)
    private String role;

    // ✅ 关键修复：增加 columnDefinition，确保数据库有默认值
    @Column(name = "user_id", unique = true, nullable = false, length = 50)
    private String userId;

    @Column(name = "real_name", length = 100)
    private String realName;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "guardian_phone", length = 20)
    private String guardianPhone;

    // ✅ 修复：增加 columnDefinition 默认值
    @Column(name = "score_greed", columnDefinition = "DOUBLE DEFAULT 0.0")
    @Builder.Default
    private Double scoreGreed = 0.0;

    @Column(name = "score_fear", columnDefinition = "DOUBLE DEFAULT 0.0")
    @Builder.Default
    private Double scoreFear = 0.0;

    @Column(name = "score_vanity", columnDefinition = "DOUBLE DEFAULT 0.0")
    @Builder.Default
    private Double scoreVanity = 0.0;

    @Column(name = "score_loneliness", columnDefinition = "DOUBLE DEFAULT 0.0")
    @Builder.Default
    private Double scoreLoneliness = 0.0;

    @Column(name = "score_credulity", columnDefinition = "DOUBLE DEFAULT 0.0")
    @Builder.Default
    private Double scoreCredulity = 0.0;

    @Column(name = "risk_level", length = 20, columnDefinition = "VARCHAR(20) DEFAULT 'NORMAL'")
    private String riskLevel;

    @Column(name = "total_risk_score", nullable = false, columnDefinition = "DOUBLE DEFAULT 0.0")
    private Double totalRiskScore;

    @Column(name = "last_active_time")
    private LocalDateTime lastActiveTime;

    @Column(name = "last_risk_time")
    private LocalDateTime lastRiskTime;

    @Column(name = "update_time")
    private LocalDateTime updateTime;

    @Column(name = "create_time", updatable = false)
    private LocalDateTime createTime;

    @Version
    private Long version;

    @PrePersist
    protected void onCreate() {
        this.createTime = LocalDateTime.now();
        if (this.userId == null || this.userId.isEmpty()) {
            this.userId = IdUtil.fastSimpleUUID();
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updateTime = LocalDateTime.now();
    }
}