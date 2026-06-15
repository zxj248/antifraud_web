package org.myitcode.antifraud_web.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.myitcode.antifraud_web.service.internal.MonthlyProfileSnapshotService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.YearMonth;

/**
 * 每月最后一天 23:00 为所有用户生成当月行为画像快照。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MonthlyProfileSnapshotJob {

    private final MonthlyProfileSnapshotService snapshotService;
    private final AntifraudConfig antifraudConfig;

    @Scheduled(cron = "0 0 23 L * *")
    public void runEndOfMonthSnapshot() {
        if (!antifraudConfig.getMemory().isMonthlySnapshotEnabled()) {
            return;
        }
        YearMonth month = YearMonth.now();
        log.info("【定时任务】开始生成 {} 月度用户画像快照", month);
        snapshotService.buildSnapshotsForAllUsers(month);
        log.info("【定时任务】{} 月度快照任务结束", month);
    }
}
