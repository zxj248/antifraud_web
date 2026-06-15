package org.myitcode.antifraud_web.dto.resp;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.myitcode.antifraud_web.entity.ForumReplyEntity;
import org.myitcode.antifraud_web.entity.ForumTopicEntity;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForumTopicDetailResponse {
    private ForumTopicEntity topic;
    private List<ForumReplyEntity> replies;
}
