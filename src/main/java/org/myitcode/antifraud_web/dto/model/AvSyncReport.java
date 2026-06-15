package org.myitcode.antifraud_web.dto.model;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AvSyncReport {

    private String status;

    @JsonProperty("overall_score")
    @JsonAlias({"overallScore", "sync_score", "syncScore", "score"})
    private Double overallScore;

    @JsonProperty("max_offset_ms")
    @JsonAlias({"maxOffsetMs", "offset_ms", "offsetMs"})
    private Double maxOffsetMs;

    private String reason;

    @Builder.Default
    @JsonProperty("suspect_segments")
    @JsonAlias({"suspectSegments", "segments", "events"})
    private List<AvSyncSegment> suspectSegments = new ArrayList<>();

    public static AvSyncReport unknown(String reason) {
        return AvSyncReport.builder()
                .status("UNKNOWN")
                .reason(reason)
                .suspectSegments(new ArrayList<>())
                .build();
    }
}
