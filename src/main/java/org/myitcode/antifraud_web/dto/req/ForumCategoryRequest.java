package org.myitcode.antifraud_web.dto.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class ForumCategoryRequest {
    private String name;
    private String description;

    @JsonProperty("sort_order")
    @JsonAlias({"sortOrder"})
    private Integer sortOrder;

    private Boolean enabled;
}
