package org.myitcode.antifraud_web.dto.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class NewsArticleRequest {
    private String title;
    private String summary;
    private String content;

    @JsonProperty("cover_image_url")
    @JsonAlias({"coverImageUrl"})
    private String coverImageUrl;

    private String category;

    @JsonProperty("source_name")
    @JsonAlias({"sourceName"})
    private String sourceName;

    @JsonProperty("source_url")
    @JsonAlias({"sourceUrl"})
    private String sourceUrl;

    @JsonProperty("tags_json")
    @JsonAlias({"tagsJson"})
    private String tagsJson;

    private Boolean pinned;
}
