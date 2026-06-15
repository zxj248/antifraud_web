package org.myitcode.antifraud_web.dto.resp;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class UserProfileResponse {
    private String userId;
    private String username;
    private String realName;
    private String phone;
    private String guardianPhone; // 监护人

    // --- 核心画像字段 ---
    private String riskLevel;
    private Double totalRiskScore;
    private Double scoreGreed;     // 贪婪
    private Double scoreFear;      // 恐惧
    private Double scoreVanity;    // 虚荣
    private Double scoreLoneliness;// 孤独
    private Double scoreCredulity; // 轻信

    private LocalDateTime lastActiveTime;

    /** 最近一次进入高风险研判的时间（便于时间轴展示） */
    @JsonProperty("last_risk_time")
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    private LocalDateTime lastRiskTime;

    /** 画像字段在库中的最近更新时间 */
    @JsonProperty("update_time")
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    private LocalDateTime updateTime;

    private LocalDateTime createTime;

    /** 持久化长期记忆条数（全量，非仅会话内加载的 TopN） */
    @JsonProperty("long_term_memory_count")
    private long longTermMemoryCount;
}