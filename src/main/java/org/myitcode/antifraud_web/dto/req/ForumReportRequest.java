package org.myitcode.antifraud_web.dto.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class ForumReportRequest {
    @JsonProperty("target_type")
    @JsonAlias({"targetType"})
    private String targetType;

    @JsonProperty("target_id")
    @JsonAlias({"targetId"})
    private Long targetId;

    private String reason;
}
