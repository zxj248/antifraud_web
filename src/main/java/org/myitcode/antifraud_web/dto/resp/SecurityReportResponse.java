package org.myitcode.antifraud_web.dto.resp;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 《安全监测报告》聚合 DTO，供前端可视化（图表/时间轴）与赛题「报告生成」对齐。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SecurityReportResponse {

    @JsonProperty("report_title")
    private String reportTitle;

    @JsonProperty("report_version")
    private String reportVersion;

    @JsonProperty("generated_at")
    private String generatedAt;

    @JsonProperty("user_block")
    private UserRiskBlock userBlock;

    /**
     * 与赛题条目的文字对齐说明（答辩材料可直接引用）。
     */
    @JsonProperty("capability_alignment")
    private Map<String, String> capabilityAlignment;

    @JsonProperty("high_risk_fraud_focus")
    private List<String> highRiskFraudFocus;

    @JsonProperty("detection_stats")
    private DetectionStats detectionStats;

    @JsonProperty("recent_detections")
    private List<DetectionLine> recentDetections;

    @JsonProperty("recent_long_term_memories")
    private List<LongTermMemoryItemResponse> recentLongTermMemories;

    @JsonProperty("defense_recommendations")
    private List<String> defenseRecommendations;

    /**
     * 前端可视化建议（柱状图/时间轴/雷达图等），非强制。
     */
    @JsonProperty("visualization_hints")
    private List<String> visualizationHints;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserRiskBlock {
        @JsonProperty("user_id")
        private String userId;
        @JsonProperty("username")
        private String username;
        @JsonProperty("real_name")
        private String realName;
        @JsonProperty("guardian_phone")
        private String guardianPhone;
        @JsonProperty("risk_level")
        private String riskLevel;
        @JsonProperty("total_risk_score")
        private Double totalRiskScore;
        @JsonProperty("long_term_memory_count")
        private long longTermMemoryCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DetectionStats {
        @JsonProperty("total_detections")
        private long totalDetections;
        @JsonProperty("high_or_block_in_recent_sample")
        private long highOrBlockInRecentSample;
        @JsonProperty("recent_sample_size")
        private int recentSampleSize;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DetectionLine {
        @JsonProperty("create_time")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        private LocalDateTime createTime;
        @JsonProperty("session_id")
        private String sessionId;
        @JsonProperty("risk_level")
        private String riskLevel;
        @JsonProperty("risk_score")
        private Double riskScore;
        @JsonProperty("fraud_type_label_hint")
        private String fraudTypeLabelHint;
        @JsonProperty("input_preview")
        private String inputPreview;
        @JsonProperty("suggestion_preview")
        private String suggestionPreview;
    }
}
