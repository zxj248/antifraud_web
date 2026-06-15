package org.myitcode.antifraud_web.bootstrap;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.entity.RiskStrategyEntity;
import org.myitcode.antifraud_web.repository.RiskStrategyConfigRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 启动时写入多角色风控阈值，使 {@code userRole} 能命中个性化策略（赛题④）。
 * 若库中已存在同 {@code user_type} 则跳过，避免覆盖运维手工配置。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RiskStrategySampleDataRunner implements ApplicationRunner {

    private final RiskStrategyConfigRepository riskStrategyConfigRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        ensureDefault();
        seedRole("ELDERLY", 58, 32, "老年人：阈值下调，更易告警/阻断");
        seedRole("STUDENT", 62, 38, "学生：兼职刷单/校园贷场景");
        seedRole("FINANCE", 60, 42, "财会人员：转账诱导类");
    }

    private void ensureDefault() {
        if (riskStrategyConfigRepository.existsByUserType("DEFAULT")) {
            return;
        }
        RiskStrategyEntity e = new RiskStrategyEntity();
        e.setUserType("DEFAULT");
        e.setBlockThreshold(62);
        e.setAlertThreshold(38);
        e.setBlockAlertMessage("高风险行为已阻断");
        e.setSoftAlertMessage("检测到可疑行为");
        riskStrategyConfigRepository.save(e);
        log.info("已初始化默认风控策略 DEFAULT");
    }

    private void seedRole(String userType, int blockPct, int alertPct, String note) {
        if (riskStrategyConfigRepository.existsByUserType(userType)) {
            return;
        }
        RiskStrategyEntity e = new RiskStrategyEntity();
        e.setUserType(userType);
        e.setBlockThreshold(blockPct);
        e.setAlertThreshold(alertPct);
        e.setBlockAlertMessage("高风险已阻断（策略：" + userType + "）");
        e.setSoftAlertMessage("可疑行为提醒（策略：" + userType + "）");
        riskStrategyConfigRepository.save(e);
        log.info("已初始化角色风控策略 {} | block={}% alert={}% | {}", userType, blockPct, alertPct, note);
    }
}
