package org.myitcode.antifraud_web.service.internal;

import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.myitcode.antifraud_web.dto.req.FraudRequest;
import org.myitcode.antifraud_web.dto.resp.FraudResponse;
import org.myitcode.antifraud_web.dto.model.LongTermMemory;
import org.myitcode.antifraud_web.dto.state.SessionState;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.repository.UserProfileRepository;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 风险评分服务 (P0 级高并发优化版)
 * 核心职责：结合短期累积分数与长期记忆，计算最终风险等级，并更新用户画像
 * 优化点：
 * 1. 移除了无效的 synchronized 块，依赖外部存储（Redis/DB）保证原子性。
 * 2. 修复了时间计算可能出现的负数问题。
 * 3. 优化了重试机制，仅对并发冲突进行重试。
 */
@Slf4j
@Component
public class RiskScoringService {

    private final UserProfileRepository profileRepository;
    private final AntifraudConfig properties;
    private final LongTermMemoryMapper memoryMapper;
    // 数据库更新最大重试次数
    private static final int MAX_RETRY = 3;

    public RiskScoringService(UserProfileRepository profileRepository, AntifraudConfig properties, LongTermMemoryMapper memoryMapper) {
        this.profileRepository = profileRepository;
        this.properties = properties;
        this.memoryMapper = memoryMapper;
    }

    /**
     * 计算动态风险分
     */
    public double calculateDynamicScore(FraudResponse modelResponse, SessionState state, Map<String, Object> behavioralContext) {
        double confidence = modelResponse.getConfidence();
        double accumulatedScore = (state != null) ? state.getAccumulatedRiskScore() : 0.0;

        // 使用配置中的权重
        double weightConf = properties.getScoring().getWeight().getConfidence();
        double weightAcc = properties.getScoring().getWeight().getAccumulated();

        double baseScore = (confidence * weightConf) + (accumulatedScore * weightAcc);
        double longTermWeight = calculateLongTermMemoryWeight(state);
        double finalScore = baseScore + (baseScore * longTermWeight);
        return Math.min(finalScore, 1.0);
    }

    /**
     * 仅基于模型/初筛置信度计算动态分（不引入会话累积分、长期记忆）。
     * 用于「本地 CNN 初筛判定正常」等早退场景，避免被历史状态误拉高到 HIGH/BLOCK。
     */
    public double calculateStatelessScoreFromConfidence(FraudResponse modelResponse) {
        if (modelResponse == null) {
            return 0.0;
        }
        double confidence = modelResponse.getConfidence();
        double weightConf = properties.getScoring().getWeight().getConfidence();
        double baseScore = confidence * weightConf;
        return Math.min(Math.max(0.0, baseScore), 1.0);
    }

    /**
     * 更新累积风险分（短期记忆）
     */
    public void updateAccumulatedScore(SessionState state, double dynamicScore) {
        if (state == null) return;

        // 使用配置中的 Alpha 系数
        double alphaNew = properties.getScoring().getAlpha().getNewScore();
        double alphaOld = properties.getScoring().getAlpha().getOldScore();

        double newAccumulatedScore = (dynamicScore * alphaNew) + (state.getAccumulatedRiskScore() * alphaOld);
        state.setAccumulatedRiskScore(newAccumulatedScore);
    }

    /**
     * 【核心】计算长期记忆权重
     * ✅ 移除了 synchronized 块。
     * 注意：在分布式环境下，清理过期记忆的操作应在 Redis 事务或 Lua 脚本中执行。
     * 如果是单机模式，建议在调用此方法的外部加锁。
     */
    public double calculateLongTermMemoryWeight(SessionState state) {
        if (state == null) return 0.0;

        List<LongTermMemory> memories = state.getLongTermMemories();
        if (memories == null || memories.isEmpty()) return 0.0;

        double weight = 0.0;
        long retentionDays = properties.getScoring().getMemoryRetentionDays();

        for (LongTermMemory memory : memories) {
            if (memory.getEventTimestamp() == null) {
                continue;
            }
            double effective = memory.getEffectiveImpact() != null
                    ? memory.getEffectiveImpact()
                    : memoryMapper.computeEffectiveImpact(memory);

            // 关键节点与分层加载的远期代表：超过保留期仍计入衰减后权重
            boolean keepOld = "CRITICAL".equals(memory.getMemoryTier()) || "MONTHLY".equals(memory.getMemoryTier());
            long daysPassed = Math.max(0, java.time.temporal.ChronoUnit.DAYS.between(memory.getEventTimestamp(), LocalDateTime.now()));
            if (daysPassed >= retentionDays && !keepOld) {
                continue;
            }
            weight += effective;
        }

        return Math.min(weight, 1.0);
    }

    /**
     * 【核心】计算长期记忆（纯计算逻辑）
     */
    public LongTermMemory calculateLongTermMemory(String userId, FraudRequest request, FraudResponse response) {
        if (request == null || response == null) {
            return null;
        }

        boolean isHighRisk = response.getDynamicRiskScore() > properties.getScoring().getHighRiskThreshold();
        boolean isSuspiciousApp = "INSTALLED_APP".equals(request.getSourceType());

        if (isHighRisk || isSuspiciousApp) {
            String detail = extractDetailText(request);
            double impact = resolveImpactScore(request, detail, isHighRisk);
            LongTermMemory mem = LongTermMemory.builder()
                    .userId(userId)
                    .deviceId(trimToNull(request.getDeviceId()))
                    .eventTimestamp(LocalDateTime.now())
                    .eventType(request.getSourceType())
                    .summary(extractSummary(request))
                    .detailText(detail)
                    .impactScore(impact)
                    .memoryTier(impact >= properties.getMemory().getCriticalImpactThreshold() ? "CRITICAL" : "RECENT")
                    .build();
            mem.setEffectiveImpact(memoryMapper.computeEffectiveImpact(mem));
            return mem;
        }
        return null;
    }

    private double resolveImpactScore(FraudRequest request, String detail, boolean isHighRisk) {
        double base = isHighRisk ? 0.65 : 0.5;
        if (detail != null) {
            if (containsAny(detail, "转账", "汇款", "验证码", "安全账户", "冻结")) {
                base = Math.max(base, 0.85);
            } else if (containsAny(detail, "理财", "投资", "返利", "中奖")) {
                base = Math.max(base, 0.75);
            }
        }
        if ("INSTALLED_APP".equals(request.getSourceType())) {
            base = Math.max(base, 0.8);
        }
        return Math.min(base, 1.0);
    }

    private String extractDetailText(FraudRequest request) {
        if (request == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (request.getText() != null && !request.getText().isBlank()) {
            sb.append(request.getText().trim());
        }
        if (request.getPackageName() != null && !request.getPackageName().isBlank()) {
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append("pkg=").append(request.getPackageName().trim());
        }
        if (request.getContextHistory() != null) {
            for (String h : request.getContextHistory()) {
                if (h != null && !h.isBlank()) {
                    if (sb.length() > 0) {
                        sb.append(" | ");
                    }
                    sb.append(h.trim());
                }
            }
        }
        String raw = sb.toString();
        return raw.length() > 2000 ? raw.substring(0, 2000) : raw;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /**
     * ✅ 核心方法：更新数据库中的用户心理画像
     * ✅ 优化：仅对 OptimisticLockingFailureException 进行重试，避免掩盖其他 Bug。
     */
    @Transactional
    public void updateUserProfile(String userId, FraudResponse response) {
        if (userId == null || response == null) return;

        int attempt = 0;
        while (attempt < MAX_RETRY) {
            try {
                // 1. 查找或创建画像
                Optional<UserEntity> userOpt = profileRepository.findByUserId(userId);
                UserEntity user = userOpt.orElseGet(() -> {
                    UserEntity newUser = new UserEntity();
                    newUser.setUserId(userId);
                    newUser.setUsername("temp_" + userId);
                    newUser.setPassword("N/A");
                    newUser.setRole("USER");
                    newUser.setRiskLevel("LOW");
                    newUser.setScoreGreed(0.0);
                    newUser.setScoreFear(0.0);
                    newUser.setScoreVanity(0.0);
                    newUser.setScoreLoneliness(0.0);
                    newUser.setScoreCredulity(0.0);
                    newUser.setTotalRiskScore(0.0);
                    return newUser;
                });

                // 2. 更新总分
                double currentScore = response.getDynamicRiskScore();
                double alpha = properties.getPsychology().getTotalScoreAlpha();
                double newTotalScore = (user.getTotalRiskScore() * (1 - alpha)) + (currentScore * alpha);
                user.setTotalRiskScore(newTotalScore);
                user.setLastActiveTime(LocalDateTime.now());

                // 3. 根据证据更新心理维度
                String evidence = response.getEvidence();
                double increment = properties.getPsychology().getScoreIncrement();
                double maxScore = properties.getPsychology().getMaxScore();
                double credulityIncrement = properties.getPsychology().getCredulityIncrement();

                if (evidence != null && !evidence.isEmpty()) {
                    if (containsAny(evidence, "转账", "投资", "收益", "返利", "中奖")) {
                        user.setScoreGreed(Math.min(user.getScoreGreed() + increment, maxScore));
                    }
                    if (containsAny(evidence, "安全账户", "逮捕", "恐吓", "通缉", "冻结")) {
                        user.setScoreFear(Math.min(user.getScoreFear() + increment, maxScore));
                    }
                    if (containsAny(evidence, "美女", "VIP", "特权", "高端", "刷单")) {
                        user.setScoreVanity(Math.min(user.getScoreVanity() + increment, maxScore));
                    }
                    if (containsAny(evidence, "交友", "寂寞", "关怀", "单身")) {
                        user.setScoreLoneliness(Math.min(user.getScoreLoneliness() + increment, maxScore));
                    }
                }

                // 只要判定为高风险，说明用户可能轻信了对方
                if (response.getDynamicRiskScore() > properties.getScoring().getHighRiskThreshold()) {
                    user.setScoreCredulity(Math.min(user.getScoreCredulity() + credulityIncrement, maxScore));
                }

                applyRiskLevelFromTotalScore(user);
                if (response.getDynamicRiskScore() > properties.getScoring().getHighRiskThreshold()) {
                    user.setLastRiskTime(LocalDateTime.now());
                }

                // 4. 保存回数据库 (此处假设 UserEntity 有 @Version 字段以触发 OptimisticLockingFailureException)
                profileRepository.save(user);
                log.info("【更新画像】用户 {} | 总分: {}", userId, String.format(Locale.ROOT, "%.2f", user.getTotalRiskScore()));
                return; // 成功则退出

            } catch (OptimisticLockingFailureException e) {
                // ✅ 仅重试并发冲突
                attempt++;
                log.warn("用户画像更新冲突 (乐观锁失败)，尝试 {}/{}，用户: {}", attempt, MAX_RETRY, userId);

                if (attempt >= MAX_RETRY) {
                    log.error("【熔断】更新画像失败次数超限，放弃重试，用户: {}", userId);
                    return;
                }

                // 指数退避 + 随机抖动
                try {
                    long sleepTime = (long) (Math.pow(2, attempt) * 10) + ThreadLocalRandom.current().nextInt(50);
                    Thread.sleep(sleepTime);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } catch (Exception e) {
                // ✅ 兜底：其他异常直接记录，不重试（防止死循环）
                log.error("【严重】更新用户画像发生非并发异常，用户: {}", userId, e);
                return;
            }
        }
    }

    private void applyRiskLevelFromTotalScore(UserEntity user) {
        if (user == null) {
            return;
        }
        double total = user.getTotalRiskScore() != null ? user.getTotalRiskScore() : 0.0;
        double hi = properties.getScoring().getHighRiskThreshold();
        double med = Math.max(0.25, hi * 0.55);
        if (total >= hi) {
            user.setRiskLevel("HIGH");
        } else if (total >= med) {
            user.setRiskLevel("MEDIUM");
        } else {
            user.setRiskLevel("LOW");
        }
    }

    // 辅助方法
    private boolean containsAny(String source, String... keywords) {
        if (source == null) return false;
        return Arrays.stream(keywords).anyMatch(source::contains);
    }

    private String extractSummary(FraudRequest request) {
        if ("INSTALLED_APP".equals(request.getSourceType()) && request.getPackageName() != null) {
            return "安装了应用: " + request.getPackageName();
        }
        String text = request.getText();
        return "高风险内容: " + (text != null && text.length() > 10 ? text.substring(0, 10) + "..." : "敏感操作");
    }
}
