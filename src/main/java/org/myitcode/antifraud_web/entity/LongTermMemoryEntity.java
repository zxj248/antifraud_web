// 文件路径: src/main/java/org/myitcode/antifraud_web/entity/LongTermMemoryEntity.java
package org.myitcode.antifraud_web.entity;

import lombok.*;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "long_term_memory_record",
        indexes = {
                @Index(name = "idx_ltm_user", columnList = "user_id"),
                @Index(name = "idx_ltm_device", columnList = "device_id"),
                @Index(name = "idx_ltm_user_time", columnList = "user_id, event_timestamp"),
                @Index(name = "idx_ltm_user_impact", columnList = "user_id, impact_score")
        })
public class LongTermMemoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 关联用户或设备
    @Column(name = "user_id", length = 64)
    private String userId;

    @Column(name = "device_id", length = 64)
    private String deviceId;

    // 事件类型 (如 INSTALLED_APP, HIGH_RISK_SMS)
    @Column(name = "event_type", length = 50)
    private String eventType;

    // 事件摘要（短，供列表/提示）
    @Column(name = "summary", length = 500)
    private String summary;

    /** 较完整上下文（话术片段、OCR 摘录等），供潜伏对比与向量化 */
    @Column(name = "detail_text", columnDefinition = "TEXT")
    private String detailText;

    /** 文本向量 JSON 数组，用于跨期语义相似度/偏离度 */
    @Column(name = "embedding_json", columnDefinition = "TEXT")
    private String embeddingJson;

    // 权重
    @Column(name = "impact_score")
    private Double impactScore;

    // 事件发生时间
    // 如果数据库字段是 event_timestamp，这行注解可以省略，JPA 会自动映射
    @Column(name = "event_timestamp")
    private LocalDateTime eventTimestamp;
}