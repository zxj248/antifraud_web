package org.myitcode.antifraud_web.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PACKAGE)
@Table(name = "fraud_detection_log",
        indexes = {
                @Index(name = "idx_user_time", columnList = "user_id, create_time"), // 联合索引
                @Index(name = "idx_session_id", columnList = "session_id")            // 单列索引
        })
public class DetectionLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", length = 64)
    private String sessionId;

    @Column(name = "user_id", length = 64)
    private String userId;

    // ✅ 修复：Service 中使用了 .deviceId()，必须添加此字段
    @Column(name = "device_id", length = 64)
    private String deviceId;

    @Column(name = "source_type", length = 50)
    private String sourceType;

    // ✅ 修复：Service 中使用了 .packageName()
    @Column(name = "package_name", length = 100)
    private String packageName;

    // ✅ 修复：Service 中使用了 .inputContent()
    @Column(name = "input_content", columnDefinition = "TEXT")
    private String inputContent;

    // ✅ 修复：Service 中使用了 .isFraud()
    @Column(name = "is_fraud")
    private Boolean isFraud;

    @Column(name = "risk_level", length = 20)
    private String riskLevel;

    // ✅ 修复：Service 中使用了 .riskScore() (对应 dynamicScore)
    @Column(name = "risk_score")
    private Double riskScore;

    // ✅ 修复：Service 中使用了 .evidence()
    @Column(name = "evidence", columnDefinition = "TEXT")
    private String evidence;

    // ✅ 修复：Service 中使用了 .suggestion()
    @Column(name = "suggestion", columnDefinition = "TEXT")
    private String suggestion;

    @Column(name = "create_time")
    private LocalDateTime createTime;

    @Column(name = "strategy_action", length = 20)
    private String strategyAction;
}