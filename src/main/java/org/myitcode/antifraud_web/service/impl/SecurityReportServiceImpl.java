package org.myitcode.antifraud_web.service.impl;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.dto.resp.LongTermMemoryItemResponse;
import org.myitcode.antifraud_web.dto.resp.SecurityReportResponse;
import org.myitcode.antifraud_web.dto.resp.SecurityReportResponse.DetectionLine;
import org.myitcode.antifraud_web.dto.resp.SecurityReportResponse.DetectionStats;
import org.myitcode.antifraud_web.dto.resp.SecurityReportResponse.UserRiskBlock;
import org.myitcode.antifraud_web.entity.DetectionLogEntity;
import org.myitcode.antifraud_web.entity.LongTermMemoryEntity;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.repository.DetectionLogRepository;
import org.myitcode.antifraud_web.repository.LongTermMemoryRepository;
import org.myitcode.antifraud_web.service.api.SecurityReportService;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class SecurityReportServiceImpl implements SecurityReportService {

    private static final Pattern FRAUD_TYPE_PATTERN = Pattern.compile("诈骗类型\\s*[：:]\\s*([^\\n\\r]+)");
    private static final int PREVIEW_LEN = 220;

    private final DetectionLogRepository detectionLogRepository;
    private final LongTermMemoryRepository longTermMemoryRepository;

    @Override
    public SecurityReportResponse buildReport(UserEntity user) {
        String userId = user.getUserId();
        long memCount = longTermMemoryRepository.countByUserId(userId);
        long totalDet = detectionLogRepository.countByUserId(userId);

        var page = detectionLogRepository.findByUserIdOrderByCreateTimeDesc(
                userId,
                PageRequest.of(0, 80, Sort.by("createTime").descending()));
        List<DetectionLogEntity> slice = page.getContent();
        long highBlock = slice.stream()
                .filter(e -> e.getRiskLevel() != null
                        && (e.getRiskLevel().equalsIgnoreCase("HIGH") || e.getRiskLevel().equalsIgnoreCase("BLOCK")))
                .count();

        List<DetectionLine> lines = new ArrayList<>();
        for (DetectionLogEntity e : slice.stream().limit(20).toList()) {
            lines.add(DetectionLine.builder()
                    .createTime(e.getCreateTime())
                    .sessionId(e.getSessionId())
                    .riskLevel(e.getRiskLevel())
                    .riskScore(e.getRiskScore())
                    .fraudTypeLabelHint(extractFraudType(e.getSuggestion()))
                    .inputPreview(shorten(e.getInputContent(), PREVIEW_LEN))
                    .suggestionPreview(shorten(e.getSuggestion(), PREVIEW_LEN))
                    .build());
        }

        var memPage = longTermMemoryRepository.findByUserIdOrderByEventTimestampDesc(
                userId,
                PageRequest.of(0, 15, Sort.by("eventTimestamp").descending()));
        List<LongTermMemoryItemResponse> memories = memPage.getContent().stream()
                .map(this::toMemoryItem)
                .toList();

        UserRiskBlock block = UserRiskBlock.builder()
                .userId(user.getUserId())
                .username(user.getUsername())
                .realName(user.getRealName())
                .guardianPhone(user.getGuardianPhone())
                .riskLevel(user.getRiskLevel())
                .totalRiskScore(user.getTotalRiskScore())
                .longTermMemoryCount(memCount)
                .build();

        Map<String, String> cap = new LinkedHashMap<>();
        cap.put("multimodal_fusion", "融合文本、图片 OCR、音频 ASR、视频抽帧、人像/多帧深伪及可选本地 TextCNN 初筛后，统一送入大模型判别。");
        cap.put("deep_learning", "深伪检测模型、TextCNN 话术初筛与远程大模型形成多级深度学习链路。");
        cap.put("high_risk_types", "重点覆盖 AI 合成语音/仿冒熟人、虚假投资理财、兼职刷单、虚假征信等话术场景（由大模型在正文中归类）。");
        cap.put("personalized_risk", "结合 Redis 会话短期累积分、MySQL 长期记忆与 risk_strategy_config 中按角色（老人/学生/财会等）配置的告警/阻断阈值。");
        cap.put("tiered_intervention", "接口返回 risk_level、intervention_level、intervention_actions，客户端映射弹窗、语音策略与流程阻断。");
        cap.put("guardian_linkage", "中高风险时 trigger_guardian_alert；prod 在本服务查 guardian_phone 并记审计日志（dev 为 Mock）。可后续接短信网关。");

        List<String> focus = List.of(
                "AI 合成语音 / 熟人声纹仿冒",
                "虚假网络投资理财",
                "兼职刷单 / 任务返利",
                "虚假征信 / 注销校园贷等");

        List<String> defense = new ArrayList<>(List.of(
                "任何「保本高收益」投资承诺均需通过官方应用或银行网点核实。",
                "涉及转账、屏幕共享、下载陌生 APK 的操作，默认先挂断再通过已知官方号码回拨核实。",
                "建议与监护人约定「安全词」，遇紧急借钱话术先二次确认身份。",
                "定期在「安全报告」中回顾近期 HIGH/BLOCK 记录，形成家庭防诈共识。"));
        slice.stream().findFirst().ifPresent(last -> {
            if (last.getSuggestion() != null && last.getSuggestion().length() > 40) {
                defense.add(1, "最近一次研判摘要：" + shorten(last.getSuggestion(), 280));
            }
        });

        List<String> viz = List.of(
                "柱状图：对 recent_detections 按 risk_level 聚合计数。",
                "时间轴：以 create_time 为横轴展示 risk_score 折线或风险点。",
                "雷达图：结合用户画像五维心理分（需另调 /api/auth/profile）展示脆弱点。",
                "词云：对 input_preview 做脱敏后提取高频诈骗关键词（前端实现）。");

        return SecurityReportResponse.builder()
                .reportTitle("安全监测报告")
                .reportVersion("1.0")
                .generatedAt(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                .userBlock(block)
                .capabilityAlignment(cap)
                .highRiskFraudFocus(focus)
                .detectionStats(DetectionStats.builder()
                        .totalDetections(totalDet)
                        .highOrBlockInRecentSample(highBlock)
                        .recentSampleSize(slice.size())
                        .build())
                .recentDetections(lines)
                .recentLongTermMemories(memories)
                .defenseRecommendations(defense)
                .visualizationHints(viz)
                .build();
    }

    private static String shorten(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.replace('\r', ' ').replace('\n', ' ').trim();
        if (t.length() <= max) {
            return t;
        }
        return t.substring(0, max) + "…";
    }

    private static String extractFraudType(String suggestion) {
        if (suggestion == null) {
            return null;
        }
        Matcher m = FRAUD_TYPE_PATTERN.matcher(suggestion);
        return m.find() ? m.group(1).trim() : null;
    }

    private LongTermMemoryItemResponse toMemoryItem(LongTermMemoryEntity e) {
        return LongTermMemoryItemResponse.builder()
                .id(e.getId())
                .eventType(e.getEventType())
                .summary(e.getSummary())
                .impactScore(e.getImpactScore())
                .eventTimestamp(e.getEventTimestamp())
                .deviceId(e.getDeviceId())
                .build();
    }
}
