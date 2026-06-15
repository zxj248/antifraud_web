package org.myitcode.antifraud_web.service.api;

import org.myitcode.antifraud_web.dto.resp.SecurityReportResponse;
import org.myitcode.antifraud_web.entity.UserEntity;

/**
 * 生成《安全监测报告》JSON，供前端做可视化报告页。
 */
public interface SecurityReportService {

    SecurityReportResponse buildReport(UserEntity user);
}
