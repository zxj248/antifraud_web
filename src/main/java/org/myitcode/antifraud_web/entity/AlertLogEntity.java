package org.myitcode.antifraud_web.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
// ✅ 修正：将 @Index 移回 @Table 内部，columnList 中填写数据库实际的列名
@Table(name = "alert_logs", indexes = {
        @Index(name = "idx_alert_user", columnList = "user_id"),
        @Index(name = "idx_alert_score", columnList = "risk_score")
})
public class AlertLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ✅ 关键：显式指定 Java 属性 userId 映射到数据库列 user_id
    @Column(name = "user_id")
    private String userId;

    @Column(name = "risk_content")
    private String riskContent;

    // ✅ 注意：这里也加上了 @Column，虽然不是必须，但为了统一风格和防止命名策略问题，建议保留
    @Column(name = "risk_score")
    private Double riskScore;

    @Column(name = "action_taken")
    private String actionTaken;

    @Column(name = "create_time")
    private LocalDateTime createTime;

    @PrePersist
    public void prePersist() {
        this.createTime = LocalDateTime.now();
    }
}