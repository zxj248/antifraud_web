package org.myitcode.antifraud_web.service.internal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.myitcode.antifraud_web.entity.LongTermMemoryEntity;
import org.myitcode.antifraud_web.entity.UserProfileSnapshotEntity;
import org.myitcode.antifraud_web.repository.LongTermMemoryRepository;
import org.myitcode.antifraud_web.repository.UserProfileSnapshotRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 实时语义偏离：将当前输入向量与约半年前（可配置）的行为基线向量对比，识别潜伏型话题漂移。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemanticDriftDetectionService {

    private final LongTermMemoryRepository memoryRepository;
    private final UserProfileSnapshotRepository snapshotRepository;
    private final TextEmbeddingService embeddingService;
    private final AntifraudConfig antifraudConfig;

    public record SemanticDriftResult(
            double driftScore,
            double similarity,
            String warningMessage,
            String baselineReference
    ) {
        public boolean isAlert() {
            return warningMessage != null && !warningMessage.isBlank();
        }
    }

    /**
     * @param currentInputText ETL 合并后的 {@code finalInputText}
     */
    public Optional<SemanticDriftResult> detectInputVsHistoricalBaseline(String userId, String currentInputText) {
        AntifraudConfig.Memory cfg = antifraudConfig.getMemory();
        if (!cfg.isSemanticDriftEnabled()) {
            return Optional.empty();
        }
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        String text = currentInputText == null ? "" : currentInputText.trim();
        if (text.length() < cfg.getSemanticDriftMinInputChars()) {
            return Optional.empty();
        }
        if (isLowSignalPlaceholder(text)) {
            return Optional.empty();
        }

        LocalDateTime now = LocalDateTime.now();
        int lookbackMonths = Math.max(1, cfg.getSemanticDriftLookbackMonths());
        LocalDateTime target = now.minusMonths(lookbackMonths);
        int windowDays = Math.max(7, cfg.getSemanticDriftWindowDays());

        BaselineVector baseline = resolveBaselineVector(userId, target, windowDays, lookbackMonths, now);
        if (baseline == null || baseline.vector() == null) {
            log.debug("语义偏离跳过：用户 {} 未找到约 {} 个月前的可向量化基线", userId, lookbackMonths);
            return Optional.empty();
        }

        float[] currentVec = embeddingService.embed(text);
        double similarity = embeddingService.cosineSimilarity(currentVec, baseline.vector());
        double drift = Math.max(0.0, Math.min(1.0, 1.0 - similarity));

        String warning = null;
        if (drift >= cfg.getSemanticDriftThreshold()) {
            warning = String.format(Locale.ROOT,
                    "【实时语义偏离】当前输入相对约 %d 个月前基线（%s）话题偏离度 %.0f%%，相似度 %.0f%%。"
                            + "若半年前多为健康/日常话题而现转向理财转账等，需警惕杀猪盘收割阶段。基线摘要：%s",
                    lookbackMonths,
                    baseline.referenceLabel(),
                    drift * 100,
                    similarity * 100,
                    truncate(baseline.summarySnippet(), 80));
        }

        log.debug("用户 {} 实时语义偏离 drift={} sim={} baseline={}",
                userId, String.format(Locale.ROOT, "%.3f", drift),
                String.format(Locale.ROOT, "%.3f", similarity), baseline.referenceLabel());

        return Optional.of(new SemanticDriftResult(drift, similarity, warning, baseline.referenceLabel()));
    }

    private BaselineVector resolveBaselineVector(
            String userId,
            LocalDateTime target,
            int windowDays,
            int lookbackMonths,
            LocalDateTime now) {
        LocalDateTime winStart = target.minusDays(windowDays);
        LocalDateTime winEnd = target.plusDays(windowDays);

        List<LongTermMemoryEntity> inWindow = memoryRepository
                .findByUserIdAndEventTimestampBetweenOrderByEventTimestampDesc(
                        userId, winStart, winEnd, PageRequest.of(0, 80));
        LongTermMemoryEntity closest = pickClosestToTarget(inWindow, target);
        if (closest != null) {
            float[] vec = resolveEntityVector(closest);
            if (vec != null) {
                return new BaselineVector(vec, formatMemoryRef(closest), snippet(closest));
            }
        }

        YearMonth targetMonth = YearMonth.from(target);
        Optional<UserProfileSnapshotEntity> snap = snapshotRepository.findByUserIdAndSnapshotMonth(userId, targetMonth.toString());
        if (snap.isPresent()) {
            float[] vec = embeddingService.parseEmbeddingJson(snap.get().getBaselineEmbeddingJson());
            if (vec == null && snap.get().getBehaviorSummary() != null) {
                vec = embeddingService.embed(snap.get().getBehaviorSummary());
            }
            if (vec != null) {
                return new BaselineVector(vec, "月度快照 " + targetMonth, snap.get().getBehaviorSummary());
            }
        }

        // 放宽：在 [target-2月, target+1月] 内找任意带向量/可重建向量的记忆
        LocalDateTime wideStart = target.minusMonths(2);
        LocalDateTime wideEnd = target.plusMonths(1);
        if (wideEnd.isAfter(now.minusDays(3))) {
            wideEnd = now.minusDays(3);
        }
        List<LongTermMemoryEntity> wide = memoryRepository.findByUserIdAndEventTimestampBetweenOrderByEventTimestampDesc(
                userId, wideStart, wideEnd, PageRequest.of(0, 120));
        closest = pickClosestToTarget(wide, target);
        if (closest != null) {
            float[] vec = resolveEntityVector(closest);
            if (vec != null) {
                return new BaselineVector(vec, formatMemoryRef(closest) + "（放宽窗口）", snippet(closest));
            }
        }

        // 最后兜底：取 lookback 之前最早的一条可向量记忆
        List<LongTermMemoryEntity> older = memoryRepository
                .findByUserIdAndEventTimestampBeforeOrderByEventTimestampDesc(
                        userId, now.minusMonths(Math.max(3, lookbackMonths - 1)),
                        PageRequest.of(0, 50));
        closest = pickClosestToTarget(older, target);
        if (closest != null) {
            float[] vec = resolveEntityVector(closest);
            if (vec != null) {
                return new BaselineVector(vec, formatMemoryRef(closest) + "（历史最近邻）", snippet(closest));
            }
        }
        return null;
    }

    private static LongTermMemoryEntity pickClosestToTarget(List<LongTermMemoryEntity> entities, LocalDateTime target) {
        if (entities == null || entities.isEmpty()) {
            return null;
        }
        return entities.stream()
                .filter(e -> e.getEventTimestamp() != null)
                .min(Comparator.comparingLong(e ->
                        Math.abs(ChronoUnit.SECONDS.between(e.getEventTimestamp(), target))))
                .orElse(null);
    }

    private float[] resolveEntityVector(LongTermMemoryEntity entity) {
        if (entity == null) {
            return null;
        }
        float[] parsed = embeddingService.parseEmbeddingJson(entity.getEmbeddingJson());
        if (parsed != null) {
            return parsed;
        }
        String corpus = joinText(entity.getDetailText(), entity.getSummary());
        if (corpus.isBlank()) {
            return null;
        }
        return embeddingService.embed(corpus);
    }

    private static String formatMemoryRef(LongTermMemoryEntity e) {
        String ts = e.getEventTimestamp() != null ? e.getEventTimestamp().toLocalDate().toString() : "?";
        String type = e.getEventType() != null ? e.getEventType() : "EVENT";
        return ts + " " + type;
    }

    private static String snippet(LongTermMemoryEntity e) {
        if (e.getSummary() != null && !e.getSummary().isBlank()) {
            return e.getSummary().trim();
        }
        return e.getDetailText() != null ? e.getDetailText().trim() : "";
    }

    private static String joinText(String detail, String summary) {
        StringBuilder sb = new StringBuilder();
        if (summary != null && !summary.isBlank()) {
            sb.append(summary.trim());
        }
        if (detail != null && !detail.isBlank()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(detail.trim());
        }
        return sb.toString();
    }

    private static boolean isLowSignalPlaceholder(String text) {
        return text.startsWith("[无法识别")
                || text.startsWith("[识别服务")
                || text.startsWith("[服务异常")
                || text.equals("[IMAGE]")
                || text.equals("[AUDIO]");
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private record BaselineVector(float[] vector, String referenceLabel, String summarySnippet) {}
}
