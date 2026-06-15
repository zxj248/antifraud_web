package org.myitcode.antifraud_web.dto.resp;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;
import org.myitcode.antifraud_web.dto.model.AvSyncSegment;
import org.myitcode.antifraud_web.dto.model.VideoTimelineEvent;

import java.util.List;
import java.util.Map;

/**
 * 反诈分析响应 DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class FraudResponse {

    /**
     * 【核心判断】是否为诈骗
     */
    @JsonProperty("is_fraud")
    private boolean isFraud;

    /**
     * 【风险等级】
     */
    @JsonProperty("risk_level")
    private String riskLevel;

    /**
     * 由通用大模型研判回包与规则推导的置信度（非原始 logits）。
     */
    @JsonProperty("confidence")
    private double confidence;

    /**
     * 【动态风险综合得分】
     */
    @JsonProperty("dynamic_risk_score")
    private double dynamicRiskScore;

    /**
     * 会话内短期累积风险分（Redis 状态），便于前端对照「长期记忆是否拉高综合分」。
     */
    @JsonProperty("accumulated_risk_score")
    private double accumulatedRiskScore;

    /**
     * 当前长期记忆对综合分的加成权重（0–1），与 {@link #dynamicRiskScore} 计算一致。
     */
    @JsonProperty("long_term_memory_weight")
    private double longTermMemoryWeight;

    /**
     * 当前输入 vs 约半年前记忆/快照向量的语义偏离度 (0–1)，无基线或未启用时为 null。
     */
    @JsonProperty("semantic_drift_score")
    private Double semanticDriftScore;

    @JsonProperty("semantic_drift_similarity")
    private Double semanticDriftSimilarity;

    @JsonProperty("semantic_drift_warning")
    private String semanticDriftWarning;

    @JsonProperty("semantic_drift_baseline_ref")
    private String semanticDriftBaselineRef;

    /**
     * 本会话已加载并参与加权的长期记忆摘要（便于前端对照权重来源；条数有上限）。
     */
    @JsonProperty("long_term_memories")
    private List<LongTermMemoryItemResponse> longTermMemories;

    /**
     * 【证据摘要】
     */
    @JsonProperty("evidence")
    private String evidence;

    /**
     * 【处置建议】
     */
    @JsonProperty("suggestion")
    private String suggestion;

    /**
     * 完整分析正文（策略合并前；常含输入与大模型研判拼接，已做思考标签清洗），供前端「详情/展开」与 suggestion 区分展示。
     */
    @JsonProperty("analysis_detail")
    private String analysisDetail;

    /**
     * 一句话摘要（由正文抽取「诈骗类型/风险评分」或截取前若干字），便于列表/卡片副标题。
     * 主气泡/详情请用 {@link #suggestion} 或 {@link #analysisDetail}，勿仅用本字段当完整回答。
     */
    @JsonProperty("brief_summary")
    private String briefSummary;

    /**
     * 从大模型研判正文中解析的诈骗类型标签（如「无风险」），解析失败时可能为空。
     */
    @JsonProperty("fraud_type_label")
    private String fraudTypeLabel;

    /**
     * 送入大模型研判的文本：用户原文、ASR 语音转写、OCR 抽字等 ETL 合并结果（截断上限见服务端），与 {@link #atfReply} 分离展示。
     */
    @JsonProperty("input_transcript")
    private String inputTranscript;

    /**
     * 通用大模型对 {@link #inputTranscript} 的研判正文（不含系统策略前缀）。
     * JSON 序列化键历史名为 {@code atf_reply}；反序列化兼容别名 {@code model_reply}。
     */
    @JsonProperty("atf_reply")
    @JsonAlias({"model_reply"})
    private String atfReply;

    /**
     * 大模型接口根字段 {@code result} 的原文（未做标签剥离），便于审计及与 {@link #suggestion} 对照。
     */
    @JsonProperty("atf_result_raw")
    @JsonAlias({"model_raw_result"})
    private String atfResultRaw;

    /**
     * 大模型研判 HTTP 响应的完整 JSON 原文（含 {@code code}、{@code result}、{@code rag_reference} 等；键名历史保留）。
     */
    @JsonProperty("atf_predict_response_json")
    private String atfPredictResponseJson;

    /**
     * 从大模型根字段 {@code rag_reference} 解析的数组（元素键名随服务端，常见含 text、risk_type、similarity）。
     */
    @JsonProperty("atf_rag_reference")
    private List<Map<String, Object>> atfRagReference;

    /**
     * 【模型建议】是否需要触发监护人预警
     */
    @JsonProperty("trigger_guardian_alert")
    private boolean triggerGuardianAlert;

    /**
     * 【业务执行结果】是否已成功通知监护人
     */
    @JsonProperty("guardian_notified")
    private boolean guardianNotified;

    /**
     * 【持续监督指令】下一步行动建议
     */
    @JsonProperty("next_action")
    private String nextAction;

    /**
     * 本次研判使用的风控策略键（与 {@code risk_strategy_config.user_type} 对应，如 DEFAULT / ELDERLY）。
     */
    @JsonProperty("applied_risk_strategy")
    private String appliedRiskStrategyUserType;

    /**
     * 分级干预强度编码，供客户端映射弹窗/语音/阻断：{@code T0_SAFE}、{@code T1_SOFT}、{@code T2_ALERT}、{@code T3_BLOCK}。
     */
    @JsonProperty("intervention_level")
    private String interventionLevel;

    /**
     * 分级干预说明（弹窗文案、语音侧建议、监护人联动等），与赛题「实时干预」对齐。
     */
    @JsonProperty("intervention_actions")
    private List<String> interventionActions;

    /**
     * 本次研判融合的多模态与模型链路标签（赛题：多模态融合 + 深度学习辅助判别）。
     * 序列化主键为 snake_case；反序列化时同时兼容驼峰键名。
     */
    @JsonProperty("multimodal_pipeline_tags")
    @JsonAlias({"multimodalPipelineTags"})
    private List<String> multimodalPipelineTags;

    /**
     * 【教育素材】相关诈骗案例列表
     */
    @JsonProperty("related_cases")
    private List<String> relatedCases;

    /**
     * 【会话追踪】会话 ID
     */
    @JsonProperty("session_id")
    private String sessionId; // ✅ 新增：sessionId 字段

    /**
     * 深伪检测：是否判定为伪造（多帧时为「任一针为真」聚合）。
     */
    @JsonProperty("deepfake_detected")
    private Boolean deepfakeDetected;

    /**
     * 深伪置信度（多帧时为各帧置信度最大值）。
     */
    @JsonProperty("deepfake_confidence")
    private Double deepfakeConfidenceValue;

    /** 送检帧数（单帧为 1；未做人像深伪为 null） */
    @JsonProperty("deepfake_frame_count")
    private Integer deepfakeFrameCount;

    /** 被判为伪造的帧数 */
    @JsonProperty("deepfake_flagged_frame_count")
    private Integer deepfakeFlaggedFrameCount;

    /** 多帧聚合说明文案 */
    @JsonProperty("deepfake_aggregate_note")
    private String deepfakeAggregateNote;

    /** 深伪接口 Realism 分值（与 Python 返回键一致） */
    @JsonProperty("deepfake_realism")
    private Double deepfakeRealism;

    /** 深伪接口 Deepfake 伪造倾向分值 */
    @JsonProperty("deepfake_synthetic_prob")
    private Double deepfakeSyntheticProb;

    @JsonProperty("video_duration_sec")
    private Double videoDurationSec;

    @JsonProperty("video_fps")
    private Double videoFps;

    @JsonProperty("video_frame_count")
    private Integer videoFrameCount;

    @JsonProperty("video_sampled_frame_count")
    private Integer videoSampledFrameCount;

    @JsonProperty("video_evidence_summary")
    private String videoEvidenceSummary;

    @JsonProperty("timeline_events")
    @JsonAlias({"video_timeline_events", "videoTimelineEvents"})
    private List<VideoTimelineEvent> timelineEvents;

    @JsonProperty("av_sync_status")
    private String avSyncStatus;

    @JsonProperty("av_sync_score")
    private Double avSyncScore;

    @JsonProperty("av_sync_max_offset_ms")
    private Double avSyncMaxOffsetMs;

    @JsonProperty("av_sync_reason")
    private String avSyncReason;

    @JsonProperty("av_sync_suspect_segments")
    private List<AvSyncSegment> avSyncSuspectSegments;

    // ==================================================
    // ✅ 新增：RAG 学习数据字段
    // ==================================================
    @JsonProperty("rag_learning_item")
    private RagLearningItem ragLearningItem;

    /**
     * ✅ 新增：RAG 学习数据内部类
     * 对应你要求的 JSON 格式：{ "文本": "...", "风险类别": "...", "评价": "..." }
     * 注意：必须加 static，否则外部类无法独立实例化它
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RagLearningItem {

        @JsonProperty("文本")
        private String textContent;

        @JsonProperty("风险类别")
        private String riskCategory;

        @JsonProperty("评价")
        private String evaluation;
    }
}
