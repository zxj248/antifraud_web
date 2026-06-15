package org.myitcode.antifraud_web.dto.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class SiteBannerRequest {
    private String title;

    @JsonProperty("image_url")
    @JsonAlias({"imageUrl"})
    private String imageUrl;

    @JsonProperty("link_url")
    @JsonAlias({"linkUrl"})
    private String linkUrl;

    private String position;

    @JsonProperty("sort_order")
    @JsonAlias({"sortOrder"})
    private Integer sortOrder;

    private Boolean enabled;

    @JsonProperty("start_time")
    @JsonAlias({"startTime"})
    private LocalDateTime startTime;

    @JsonProperty("end_time")
    @JsonAlias({"endTime"})
    private LocalDateTime endTime;
}
