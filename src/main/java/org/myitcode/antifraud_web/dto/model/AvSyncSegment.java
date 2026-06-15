package org.myitcode.antifraud_web.dto.model;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AvSyncSegment {

    @JsonProperty("start_sec")
    @JsonAlias({"startSec", "start"})
    private Double startSec;

    @JsonProperty("end_sec")
    @JsonAlias({"endSec", "end"})
    private Double endSec;

    @JsonProperty("offset_ms")
    @JsonAlias({"offsetMs", "audio_video_offset_ms"})
    private Double offsetMs;

    @JsonProperty("sync_score")
    @JsonAlias({"syncScore", "score"})
    private Double syncScore;

    private String status;

    private String reason;
}
