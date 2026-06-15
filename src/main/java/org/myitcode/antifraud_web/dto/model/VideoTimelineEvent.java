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
public class VideoTimelineEvent {

    @JsonProperty("start_sec")
    @JsonAlias({"startSec"})
    private Double startSec;

    @JsonProperty("end_sec")
    @JsonAlias({"endSec"})
    private Double endSec;

    @JsonProperty("timestamp_sec")
    @JsonAlias({"timestampSec"})
    private Double timestampSec;

    private String type;

    private String severity;

    private String title;

    private String detail;

    @JsonProperty("frame_index")
    @JsonAlias({"frameIndex"})
    private Integer frameIndex;

    private Double score;
}
