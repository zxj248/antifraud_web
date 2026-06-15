package org.myitcode.antifraud_web.entity;

import jakarta.persistence.*;
import lombok.Data;

@Entity
@Table(name = "risk_strategy_config")
@Data
public class RiskStrategyEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_type", nullable = false, unique = true)
    private String userType;

    @Column(name = "block_threshold")
    private Integer blockThreshold = 62;

    @Column(name = "alert_threshold")
    private Integer alertThreshold = 38;

    @Column(name = "block_alert_message", columnDefinition = "TEXT")
    private String blockAlertMessage = "高风险行为已阻断";

    @Column(name = "soft_alert_message", columnDefinition = "TEXT")
    private String softAlertMessage = "检测到可疑行为";
}