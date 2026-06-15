package org.myitcode.antifraud_web.dto.req;

import lombok.Data;

@Data
public class MobileAnalysisRequest {
    /**
     * 待检测的文本内容（如短信、通话记录、APP描述）
     */
    private String content;

    /**
     * 数据来源类型 (SMS, CALL_LOG, INSTALLED_APP, SCREEN_OCR)
     */
    private String sourceType;

    /**
     * 设备唯一标识（可选，用于关联会话）
     */
    private String deviceId;
}