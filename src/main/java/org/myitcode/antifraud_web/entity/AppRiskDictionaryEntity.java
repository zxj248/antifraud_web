package org.myitcode.antifraud_web.entity;

import lombok.*;
import jakarta.persistence.*;

@Entity
// ✅ 修改 1：表名与截图一致
@Table(name = "app_risk_dictionary")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppRiskDictionaryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 包名，如 com.example.scam
    @Column(name = "package_name", length = 128, unique = true, nullable = false)
    private String packageName;

    // 风险等级
    @Column(name = "risk_level", length = 20)
    private String riskLevel;

    // 应用名称
    @Column(name = "app_name", length = 128)
    private String appName;

    // 描述/备注
    @Column(name = "description", columnDefinition = "TEXT")
    private String description;
}