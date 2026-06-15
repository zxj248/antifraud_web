package org.myitcode.antifraud_web.service.internal;

import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.myitcode.antifraud_web.dto.model.LongTermMemory;
import org.myitcode.antifraud_web.entity.LongTermMemoryEntity;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Component
public class LongTermMemoryMapper {

    private final AntifraudConfig antifraudConfig;

    public LongTermMemoryMapper(AntifraudConfig antifraudConfig) {
        this.antifraudConfig = antifraudConfig;
    }

    public LongTermMemory toDto(LongTermMemoryEntity entity, String memoryTier) {
        if (entity == null) {
            return null;
        }
        double impact = entity.getImpactScore() != null ? entity.getImpactScore() : 0.0;
        LongTermMemory dto = LongTermMemory.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .deviceId(entity.getDeviceId())
                .eventType(entity.getEventType())
                .summary(entity.getSummary())
                .detailText(entity.getDetailText())
                .embeddingJson(entity.getEmbeddingJson())
                .impactScore(impact)
                .eventTimestamp(entity.getEventTimestamp())
                .memoryTier(memoryTier)
                .build();
        dto.setEffectiveImpact(computeEffectiveImpact(dto));
        return dto;
    }

    public double computeEffectiveImpact(LongTermMemory memory) {
        if (memory == null) {
            return 0.0;
        }
        AntifraudConfig.Memory cfg = antifraudConfig.getMemory();
        LocalDateTime ts = memory.getEventTimestamp();
        if (ts == null) {
            return memory.getImpactScore();
        }
        LocalDateTime now = LocalDateTime.now();
        long days = Math.max(0, ChronoUnit.DAYS.between(ts, now));
        double halfLife = Math.max(1, cfg.getDecayHalfLifeDays());
        double decay = Math.pow(0.5, days / halfLife);
        double boost = days <= cfg.getRecentBoostDays() ? cfg.getRecentBoostMultiplier() : 1.0;
        if ("CRITICAL".equals(memory.getMemoryTier())) {
            decay = Math.max(decay, 0.35);
        }
        return memory.getImpactScore() * decay * boost;
    }
}
