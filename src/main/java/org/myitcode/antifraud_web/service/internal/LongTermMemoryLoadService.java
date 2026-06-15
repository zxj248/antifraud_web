package org.myitcode.antifraud_web.service.internal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.myitcode.antifraud_web.dto.model.LongTermMemory;
import org.myitcode.antifraud_web.entity.LongTermMemoryEntity;
import org.myitcode.antifraud_web.entity.UserProfileSnapshotEntity;
import org.myitcode.antifraud_web.repository.LongTermMemoryRepository;
import org.myitcode.antifraud_web.repository.UserProfileSnapshotRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 分层加载长期记忆：近期全量 + 每月代表 + 高影响关键节点，替代「仅最新 50 条」硬截断。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LongTermMemoryLoadService {

    private final LongTermMemoryRepository memoryRepository;
    private final UserProfileSnapshotRepository snapshotRepository;
    private final LongTermMemoryMapper memoryMapper;
    private final TextEmbeddingService embeddingService;
    private final AntifraudConfig antifraudConfig;

    public record MemoryLoadResult(List<LongTermMemory> memories, Optional<String> profileDriftWarning) {}

    public MemoryLoadResult loadForSession(String userId) {
        if (userId == null || userId.isBlank()) {
            return new MemoryLoadResult(List.of(), Optional.empty());
        }
        AntifraudConfig.Memory cfg = antifraudConfig.getMemory();
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime recentCutoff = now.minusDays(cfg.getRecentDays());

        Map<Long, LongTermMemory> merged = new LinkedHashMap<>();

        List<LongTermMemoryEntity> recentEntities = memoryRepository
                .findByUserIdAndEventTimestampAfterOrderByEventTimestampDesc(
                        userId, recentCutoff, PageRequest.of(0, cfg.getRecentMaxRecords()));
        putTier(merged, recentEntities, "RECENT", cfg.getSessionMaxTotal());

        List<LongTermMemoryEntity> criticalEntities = memoryRepository
                .findByUserIdAndImpactScoreGreaterThanEqualOrderByImpactScoreDescEventTimestampDesc(
                        userId, cfg.getCriticalImpactThreshold(),
                        PageRequest.of(0, cfg.getCriticalMaxRecords()));
        putTier(merged, criticalEntities, "CRITICAL", cfg.getSessionMaxTotal());

        YearMonth currentMonth = YearMonth.from(now);
        LocalDateTime monthlyStart = currentMonth.minusMonths(cfg.getMonthlyLookbackMonths()).atDay(1).atStartOfDay();
        List<LongTermMemoryEntity> midRange = memoryRepository.findByUserIdAndEventTimestampBetweenOrderByEventTimestampDesc(
                userId, monthlyStart, recentCutoff,
                PageRequest.of(0, Math.max(500, cfg.getMonthlyMaxRecords() * 50)));
        List<LongTermMemoryEntity> monthlyPicks = pickMonthlyRepresentatives(midRange, cfg.getMonthlyMaxRecords());
        putTier(merged, monthlyPicks, "MONTHLY", cfg.getSessionMaxTotal());

        List<LongTermMemory> result = new ArrayList<>(merged.values());
        result.sort(Comparator
                .comparing((LongTermMemory m) -> m.getEffectiveImpact() != null ? m.getEffectiveImpact() : 0.0)
                .reversed()
                .thenComparing(LongTermMemory::getEventTimestamp, Comparator.nullsLast(Comparator.reverseOrder())));

        Optional<String> drift = detectProfileDrift(userId);
        log.debug("用户 {} 分层记忆加载: recent={}, critical={}, monthly={}, total={}",
                userId, recentEntities.size(), criticalEntities.size(), monthlyPicks.size(), result.size());
        return new MemoryLoadResult(result, drift);
    }

    private void putTier(Map<Long, LongTermMemory> merged, List<LongTermMemoryEntity> entities, String tier, int maxTotal) {
        if (entities == null) {
            return;
        }
        for (LongTermMemoryEntity e : entities) {
            if (merged.size() >= maxTotal) {
                break;
            }
            if (e.getId() == null) {
                continue;
            }
            merged.putIfAbsent(e.getId(), memoryMapper.toDto(e, tier));
        }
    }

    private List<LongTermMemoryEntity> pickMonthlyRepresentatives(List<LongTermMemoryEntity> entities, int maxMonths) {
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }
        Map<YearMonth, LongTermMemoryEntity> best = new TreeMap<>();
        for (LongTermMemoryEntity e : entities) {
            if (e.getEventTimestamp() == null) {
                continue;
            }
            YearMonth ym = YearMonth.from(e.getEventTimestamp());
            LongTermMemoryEntity cur = best.get(ym);
            double score = e.getImpactScore() != null ? e.getImpactScore() : 0.0;
            if (cur == null) {
                best.put(ym, e);
            } else {
                double curScore = cur.getImpactScore() != null ? cur.getImpactScore() : 0.0;
                if (score > curScore || (score == curScore && e.getEventTimestamp().isAfter(cur.getEventTimestamp()))) {
                    best.put(ym, e);
                }
            }
        }
        return best.values().stream()
                .sorted(Comparator.comparing(LongTermMemoryEntity::getEventTimestamp).reversed())
                .limit(maxMonths)
                .collect(Collectors.toList());
    }

    private Optional<String> detectProfileDrift(String userId) {
        AntifraudConfig.Memory cfg = antifraudConfig.getMemory();
        List<UserProfileSnapshotEntity> snaps = snapshotRepository.findTop2ByUserIdOrderBySnapshotMonthDesc(userId);
        if (snaps.size() < 2) {
            return Optional.empty();
        }
        UserProfileSnapshotEntity latest = snaps.get(0);
        UserProfileSnapshotEntity previous = snaps.get(1);
        float[] a = embeddingService.parseEmbeddingJson(latest.getBaselineEmbeddingJson());
        float[] b = embeddingService.parseEmbeddingJson(previous.getBaselineEmbeddingJson());
        if (a == null || b == null) {
            return Optional.empty();
        }
        double sim = embeddingService.cosineSimilarity(a, b);
        double drift = 1.0 - sim;
        if (drift >= cfg.getProfileDriftThreshold()) {
            return Optional.of(String.format(Locale.ROOT,
                    "【行为基线偏移】%s 相对 %s 语义偏离度 %.0f%%（信任联系人/话题可能发生缓慢变化，需警惕杀猪盘铺垫）",
                    latest.getSnapshotMonth(), previous.getSnapshotMonth(), drift * 100));
        }
        return Optional.empty();
    }
}
