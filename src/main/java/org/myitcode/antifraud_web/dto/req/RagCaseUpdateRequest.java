package org.myitcode.antifraud_web.dto.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * 前端显式推送 RAG 案例更新的请求体。
 * Python 侧入库/向量化在其服务完成；本端仅转发。
 */
@Data
public class RagCaseUpdateRequest {

    /** 可选：前端不传时可由 Token 注入或使用当前会话用户 */
    private String userId;

    /** 当前会话 ID（可选，便于审计/追踪） */
    @JsonProperty("session_id")
    @JsonAlias({"sessionId"})
    private String sessionId;

    /** 案例输入/问题（用于检索侧 query） */
    @JsonProperty("current_query")
    @JsonAlias({"currentQuery", "query"})
    private String currentQuery;

    /** 案例对应的结论/处置建议（用于检索侧 answer/response） */
    @JsonProperty("current_response")
    @JsonAlias({"currentResponse", "response", "answer"})
    private String currentResponse;

    /** 可选：综合风险分 0-1 */
    @JsonProperty("risk_score")
    @JsonAlias({"riskScore"})
    private Double riskScore;

    /** 可选：SAFE/HIGH/BLOCK */
    @JsonProperty("risk_level")
    @JsonAlias({"riskLevel"})
    private String riskLevel;

    /** 可选：ALLOW/ALERT/BLOCK */
    @JsonProperty("next_action")
    @JsonAlias({"nextAction"})
    private String nextAction;

    /** 可选：SMS/CALL_LOG/... */
    @JsonProperty("source_type")
    @JsonAlias({"sourceType"})
    private String sourceType;
}

