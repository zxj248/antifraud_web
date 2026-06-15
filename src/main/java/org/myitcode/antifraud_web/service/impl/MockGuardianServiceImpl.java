package org.myitcode.antifraud_web.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.service.api.GuardianService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@Profile({"dev", "default"})
public class MockGuardianServiceImpl implements GuardianService {

    @Override
    public boolean triggerAlert(String userId, String riskLevel, String suggestion) {
        log.info("🟢 [MOCK 模式] 模拟触发监护人预警...");
        log.info("   -> 用户 ID: {}", userId);
        log.info("   -> 风险等级: {}", riskLevel);
        log.info("   -> 处置建议: {}", suggestion);

        // 模拟网络延迟
        try { Thread.sleep(200); } catch (InterruptedException e) {}

        log.info("🟢 [MOCK 模式] 模拟发送成功！（未写库、未发短信）");
        return true;
    }
}