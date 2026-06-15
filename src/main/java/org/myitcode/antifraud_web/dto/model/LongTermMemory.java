package org.myitcode.antifraud_web.dto.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

/**
 * 【长期记忆实体】
 * 1. 作为数据库实体的 DTO 映射
 * 2. 作为计算服务的返回值 (Event)
 * 3. 用于记录用户跨越较长时间周期（如90天）的关键风险行为
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LongTermMemory {

    /** 数据库主键（从库加载时有值；新建尚未落库的记忆为 null） */
    private Long id;

    /**
     * 用户 ID
     * ✅ 新增：用于计算服务返回时携带用户标识，方便调用层直接落库
     */
    private String userId;

    /** 设备维度追踪（可选） */
    private String deviceId;

    /**
     * 事件发生时间
     */
    private LocalDateTime eventTimestamp;

    /**
     * 事件类型
     * 例如：INSTALLED_APP (安装应用), HIGH_RISK_SMS (高风险短信)
     */
    private String eventType;

    /**
     * 事件摘要
     * 例如："安装了XX财富APP"
     */
    private String summary;

    /**
     * 影响权重 (0.0 - 1.0)
     * 该事件对长期风险画像的贡献度
     */
    private double impactScore;

    /** 较完整上下文（持久化 detail_text） */
    private String detailText;

    /** 向量 JSON（持久化 embedding_json） */
    private String embeddingJson;

    /**
     * 加载分层：RECENT / MONTHLY / CRITICAL（仅会话内使用，不落库）
     */
    private String memoryTier;

    /**
     * 经时间衰减与近期加权后的有效分（仅计算用）
     */
    private Double effectiveImpact;
}