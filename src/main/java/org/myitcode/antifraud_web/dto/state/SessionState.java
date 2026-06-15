package org.myitcode.antifraud_web.dto.state;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.myitcode.antifraud_web.dto.model.LongTermMemory;

import java.util.ArrayList;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SessionState {

    private String userId;
    private String sessionId;

    /**
     * 【短期记忆】累积风险分 (0.0 - 1.0)
     */
    private double accumulatedRiskScore = 0.0;

    /**
     * 【短期记忆】会话内的对话历史
     */
    @JsonProperty
    private List<String> conversationHistory = new ArrayList<>();

    /**
     * 【长期记忆】关键行为记录库
     */
    @JsonProperty
    private List<LongTermMemory> longTermMemories = new ArrayList<>();

    /** 跨月行为基线偏移预警（分层加载时计算，供 ETL 写入大模型 hints） */
    private String profileDriftWarning;

    /** 最近 1–2 个月月度画像摘要 */
    private List<String> profileBaselineHints = new ArrayList<>();

    // ✅ 新增：最后交互时间（时间戳）
    // 使用 long 类型，方便计算时间差，也节省 Redis 空间
    private long lastInteractionTime = System.currentTimeMillis();

    // ✅ 新增：请求类型（用于统计或日志）
    private String requestType;

    private String deviceId;

    /**
     * 最近一次模型分析关键信息（用于会话列表摘要展示）
     */
    private Double lastRiskScore;
    private String lastRiskLevel;
    private String lastNextAction;

    /**
     * 会话内图片历史（Base64，不含 data:image/... 前缀）
     * 仅用于前端回显最近图片，避免点进会话看不到之前发的图
     */
    @JsonProperty
    private List<String> imageBase64History = new ArrayList<>();

    /**
     * 会话内图片引用。为避免 Redis 保存大块 Base64，仅记录 sha/size 等可追踪引用。
     */
    @JsonProperty
    private List<String> imageMediaRefs = new ArrayList<>();

    /**
     * 会话内音频历史（Base64，不含 data:audio/... 前缀）
     * 用于前端点进会话回显/回放最近音频
     */
    @JsonProperty
    private List<String> audioBase64History = new ArrayList<>();

    /**
     * 会话内音频引用。实际音频应由对象存储/文件服务保存，这里只保留轻量引用。
     */
    @JsonProperty
    private List<String> audioMediaRefs = new ArrayList<>();

    /**
     * 与 audioBase64History 一一对应的音频 MIME 类型（例如 audio/wav、audio/mpeg）
     */
    @JsonProperty
    private List<String> audioMimeTypeHistory = new ArrayList<>();
}
