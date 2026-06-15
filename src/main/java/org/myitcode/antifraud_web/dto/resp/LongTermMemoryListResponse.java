package org.myitcode.antifraud_web.dto.resp;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 分页的长期记忆列表（用户中心 / 演示大屏）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LongTermMemoryListResponse {

    @JsonProperty("items")
    private List<LongTermMemoryItemResponse> items;

    @JsonProperty("total_elements")
    private long totalElements;

    @JsonProperty("page")
    private int page;

    @JsonProperty("size")
    private int size;

    @JsonProperty("total_pages")
    private int totalPages;
}
