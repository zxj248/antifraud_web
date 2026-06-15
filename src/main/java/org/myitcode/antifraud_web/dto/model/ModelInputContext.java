package org.myitcode.antifraud_web.dto.model;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.ArrayList;
import java.util.List;

/**
 * 发送给大模型组的标准化输入上下文
 * 后端 A 只负责清洗和组装数据，不负责生成 Prompt
 */
@Builder
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ModelInputContext {

    /** 用户唯一标识 */
    private String userId;

    /** 用户角色标签 (用于大模型侧的策略路由) */
    private String userRole;

    /** 会话 ID (用于持续监督追踪) */
    private String sessionId;

    /**
     * 【最终输入】给大模型的文本内容
     * 由后端 A 拼接：[图片识别文字] + [纯文本] + [语音转写文字]
     */
    private String finalInputText;

    /** 【原始】音频数据 (Base64)，与预测接口顶层 {@code audio_base64} 对齐，Map 序列化键为 snake_case */
    @JsonProperty("raw_audio_base64")
    @JsonAlias({"rawAudioBase64"})
    private String rawAudioBase64;

    /** 【原始】图片/视频帧数据 (Base64)，与预测接口顶层 {@code image_base64} 对齐 */
    @JsonProperty("raw_image_base64")
    @JsonAlias({"rawImageBase64"})
    private String rawImageBase64;

    // ✅ 人脸照片数据 (Base64)，与预测接口顶层 {@code face_image_base64} 对齐
    @JsonProperty("face_image_base64")
    @JsonAlias({"faceImageBase64"})
    private String faceImageBase64;

    /**
     * 【新增】深度伪造检测结果
     * 由 /deepfake/detect 接口返回，标识是否检测到 AI 换脸/伪造
     */
    private Boolean deepfakeResult;

    /**
     * 【新增】深度伪造检测置信度
     * 范围 0.0 - 1.0，值越高表示伪造的可能性越大
     */
    private Double deepfakeConfidence;

    /** 与 Python 接口一致：{@code Realism} 分数（若接口未返回则为 null） */
    @JsonProperty("deepfake_realism")
    @JsonAlias({"deepfakeRealism"})
    private Double deepfakeRealism;

    /** 与 Python 接口一致：{@code Deepfake} 伪造倾向分数（若接口未返回则为 null） */
    @JsonProperty("deepfake_synthetic_prob")
    @JsonAlias({"deepfakeSyntheticProb"})
    private Double deepfakeSyntheticProb;

    /** 多帧深伪：送检帧数（单帧时为 1，未做人像检测时为 null） */
    private Integer deepfakeFrameCount;

    /** 多帧深伪：被判为伪造的帧数 */
    private Integer deepfakeFlaggedFrames;

    /** 多帧深伪聚合说明（供大模型 / 前端展示） */
    private String deepfakeAggregateNote;

    /**
     * 【新增】来源包名
     * 用于标识数据来源，例如：com.tencent.mm (微信), com.android.mms (系统短信)
     * 帮助大模型判断是应用内诈骗还是系统级诈骗
     */
    private String packageName;

    /** 历史对话列表 */
    private List<String> conversationHistory;

    /** 当前时间戳 */
    private long timestamp;

    /**
     * 单张 {@code IMAGE} 主图时的本地语义初判：{@code TEXT_LIKE} 走 OCR、{@code PORTRAIT_LIKE} 走深伪并跳过全文 OCR；
     * 未参与初判或未分类时为 null。
     */
    @JsonProperty("image_semantic_kind")
    @JsonAlias({"imageSemanticKind"})
    private String imageSemanticKind;

    /**
     * 供大模型侧参考的近期风险记忆摘要（由后端从持久化记忆加载后压缩生成，条数与长度均受限）。
     */
    @Builder.Default
    @JsonProperty("long_term_memory_hints")
    @JsonAlias({"longTermMemoryHints"})
    private List<String> longTermMemoryHints = new ArrayList<>();

    /** 月度行为画像基线（最近 1–2 个月快照摘要） */
    @Builder.Default
    @JsonProperty("profile_baseline_hints")
    @JsonAlias({"profileBaselineHints"})
    private List<String> profileBaselineHints = new ArrayList<>();

    /** 当前输入相对约半年前基线的语义偏离度 (0–1)，无基线时为 null */
    @JsonProperty("semantic_drift_score")
    @JsonAlias({"semanticDriftScore"})
    private Double semanticDriftScore;

    /** 相似度 (0–1)，无基线时为 null */
    @JsonProperty("semantic_drift_similarity")
    @JsonAlias({"semanticDriftSimilarity"})
    private Double semanticDriftSimilarity;

    /** 实时语义偏离预警文案（超阈值时非空） */
    @JsonProperty("semantic_drift_warning")
    @JsonAlias({"semanticDriftWarning"})
    private String semanticDriftWarning;

    @JsonProperty("semantic_drift_baseline_ref")
    @JsonAlias({"semanticDriftBaselineRef"})
    private String semanticDriftBaselineRef;

    /**
     * ASR 返回的「字幕表 / SRT 时间轴」全文（与 {@link #finalInputText} 分离）；供检测日志落库，不送入大模型 {@code user_input}。
     * 单次请求多次 ASR（如视频+附加音频）时由 ETL 以分隔线拼接。
     */
    @JsonProperty("asr_subtitle_for_storage")
    @JsonAlias({"asrSubtitleForStorage"})
    private String asrSubtitleForStorage;

    @JsonProperty("video_duration_sec")
    @JsonAlias({"videoDurationSec"})
    private Double videoDurationSec;

    @JsonProperty("video_fps")
    @JsonAlias({"videoFps"})
    private Double videoFps;

    @JsonProperty("video_frame_count")
    @JsonAlias({"videoFrameCount"})
    private Integer videoFrameCount;

    @JsonProperty("video_sampled_frame_count")
    @JsonAlias({"videoSampledFrameCount"})
    private Integer videoSampledFrameCount;

    @JsonProperty("video_evidence_summary")
    @JsonAlias({"videoEvidenceSummary"})
    private String videoEvidenceSummary;

    @Builder.Default
    @JsonProperty("video_timeline_events")
    @JsonAlias({"videoTimelineEvents", "timeline_events", "timelineEvents"})
    private List<VideoTimelineEvent> videoTimelineEvents = new ArrayList<>();

    @JsonProperty("av_sync_status")
    @JsonAlias({"avSyncStatus"})
    private String avSyncStatus;

    @JsonProperty("av_sync_score")
    @JsonAlias({"avSyncScore"})
    private Double avSyncScore;

    @JsonProperty("av_sync_max_offset_ms")
    @JsonAlias({"avSyncMaxOffsetMs"})
    private Double avSyncMaxOffsetMs;

    @JsonProperty("av_sync_reason")
    @JsonAlias({"avSyncReason"})
    private String avSyncReason;

    @Builder.Default
    @JsonProperty("av_sync_suspect_segments")
    @JsonAlias({"avSyncSuspectSegments"})
    private List<AvSyncSegment> avSyncSuspectSegments = new ArrayList<>();
}
