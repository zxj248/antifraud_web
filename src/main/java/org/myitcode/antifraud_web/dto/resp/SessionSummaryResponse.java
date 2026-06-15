package org.myitcode.antifraud_web.dto.resp;

import lombok.Builder;
import lombok.Data;

/**
 * 会话列表展示用摘要
 */
@Data
@Builder
public class SessionSummaryResponse {
    private String sessionId;
    private long lastInteractionTime;
    /**
     * 用于列表展示的简短摘要（输入/模型结论拼接）
     */
    private String preview;
    private Double lastRiskScore;
    private String lastRiskLevel;
    private String lastNextAction;
}

