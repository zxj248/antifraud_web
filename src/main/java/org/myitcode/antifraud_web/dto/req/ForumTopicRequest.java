package org.myitcode.antifraud_web.dto.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class ForumTopicRequest {
    @JsonProperty("category_id")
    @JsonAlias({"categoryId"})
    private Long categoryId;

    private String title;
    private String content;
}
