package org.myitcode.antifraud_web.service.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.myitcode.antifraud_web.entity.DetectionLogEntity;
import org.myitcode.antifraud_web.entity.LongTermMemoryEntity;
import org.myitcode.antifraud_web.entity.UserProfileSnapshotEntity;
import org.myitcode.antifraud_web.repository.DetectionLogRepository;
import org.myitcode.antifraud_web.repository.LongTermMemoryRepository;
import org.myitcode.antifraud_web.repository.UserProfileRepository;
import org.myitcode.antifraud_web.repository.UserProfileSnapshotRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MonthlyProfileSnapshotService {

    private static final Pattern CONTACT_PATTERN = Pattern.compile(
            "(子女|儿子|女儿|老伴|配偶|医生|老师|理财师|导师|客服|民警|邻居|[\\u4e00-\\u9fa5]{2,6}(?:哥|姐|叔|姨|爷|奶))");
    private static final Pattern SITE_PATTERN = Pattern.compile(
            "(https?://[\\w\\-./?#&=%+]+|[\\w\\-]+\\.(?:com|cn|net|org|top|vip|shop|xyz))", Pattern.CASE_INSENSITIVE);

    private final UserProfileSnapshotRepository snapshotRepository;
    private final LongTermMemoryRepository memoryRepository;
    private final DetectionLogRepository detectionLogRepository;
    private final UserProfileRepository userProfileRepository;
    private final TextEmbeddingService embeddingService;
    private final ObjectMapper objectMapper;
    private final AntifraudConfig antifraudConfig;

    @Transactional
    public void buildSnapshotForUser(String userId, YearMonth month) {
        if (userId == null || userId.isBlank() || month == null) {
            return;
        }
        if (!antifraudConfig.getMemory().isMonthlySnapshotEnabled()) {
            return;
        }
        LocalDateTime start = month.atDay(1).atStartOfDay();
        LocalDateTime end = month.plusMonths(1).atDay(1).atStartOfDay();

        List<LongTermMemoryEntity> memories = memoryRepository.findByUserIdAndEventTimestampBetweenOrderByEventTimestampDesc(
                userId, start, end, PageRequest.of(0, 500));
        List<DetectionLogEntity> logs = detectionLogRepository
                .findByUserIdAndCreateTimeBetweenOrderByCreateTimeDesc(userId, start, end, PageRequest.of(0, 500));

        StringBuilder corpus = new StringBuilder();
        Map<String, Integer> wordFreq = new HashMap<>();
        Set<String> contacts = new LinkedHashSet<>();
        Set<String> sites = new LinkedHashSet<>();

        for (LongTermMemoryEntity m : memories) {
            appendText(corpus, m.getSummary());
            appendText(corpus, m.getDetailText());
            tallyKeywords(m.getSummary(), wordFreq);
            tallyKeywords(m.getDetailText(), wordFreq);
            extractContacts(m.getSummary(), contacts);
            extractContacts(m.getDetailText(), contacts);
            extractSites(m.getSummary(), sites);
            extractSites(m.getDetailText(), sites);
        }
        for (DetectionLogEntity d : logs) {
            appendText(corpus, d.getInputContent());
            appendText(corpus, d.getEvidence());
            tallyKeywords(d.getInputContent(), wordFreq);
            extractContacts(d.getInputContent(), contacts);
            extractSites(d.getInputContent(), sites);
            if (d.getPackageName() != null && !d.getPackageName().isBlank()) {
                sites.add(d.getPackageName().trim());
            }
        }

        List<String> topKeywords = wordFreq.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(15)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        String summary = buildSummary(month, topKeywords, contacts, sites);
        String embedJson = embeddingService.embedToJson(corpus.toString());

        try {
            UserProfileSnapshotEntity entity = snapshotRepository
                    .findByUserIdAndSnapshotMonth(userId, month.toString())
                    .orElseGet(UserProfileSnapshotEntity::new);
            entity.setUserId(userId);
            entity.setSnapshotMonth(month.toString());
            entity.setTopKeywordsJson(objectMapper.writeValueAsString(topKeywords));
            entity.setTrustedContactsJson(objectMapper.writeValueAsString(new ArrayList<>(contacts)));
            entity.setFrequentSitesJson(objectMapper.writeValueAsString(new ArrayList<>(sites)));
            entity.setBehaviorSummary(summary);
            entity.setBaselineEmbeddingJson(embedJson);
            entity.setGeneratedAt(LocalDateTime.now());
            snapshotRepository.save(entity);
            log.info("月度画像快照已生成: userId={}, month={}", userId, month);
        } catch (Exception e) {
            log.error("月度画像快照保存失败: userId={}, month={}", userId, month, e);
        }
    }

    @Transactional
    public void buildSnapshotsForAllUsers(YearMonth month) {
        Set<String> userIds = new LinkedHashSet<>();
        userProfileRepository.findAll().forEach(u -> {
            if (u.getUserId() != null && !u.getUserId().isBlank()) {
                userIds.add(u.getUserId());
            }
        });
        try {
            List<String> fromMem = memoryRepository.findDistinctUserIds();
            if (fromMem != null) {
                userIds.addAll(fromMem);
            }
        } catch (Exception e) {
            log.debug("distinct userId from memory skipped: {}", e.getMessage());
        }
        for (String uid : userIds) {
            try {
                buildSnapshotForUser(uid, month);
            } catch (Exception e) {
                log.warn("用户 {} 月度快照失败: {}", uid, e.getMessage());
            }
        }
    }

    public List<String> buildProfileBaselineHints(String userId) {
        List<UserProfileSnapshotEntity> snaps = snapshotRepository.findTop2ByUserIdOrderBySnapshotMonthDesc(userId);
        if (snaps.isEmpty()) {
            return List.of();
        }
        List<String> hints = new ArrayList<>();
        for (UserProfileSnapshotEntity s : snaps) {
            String line = String.format(Locale.ROOT, "[月度基线 %s] %s",
                    s.getSnapshotMonth(),
                    s.getBehaviorSummary() != null ? s.getBehaviorSummary() : "");
            if (line.length() > 280) {
                line = line.substring(0, 280) + "…";
            }
            hints.add(line);
        }
        return hints;
    }

    private static String buildSummary(YearMonth month, List<String> keywords, Set<String> contacts, Set<String> sites) {
        return String.format(Locale.ROOT, "%s 高频词=%s；信任联系人=%s；常访问=%s",
                month,
                keywords.isEmpty() ? "—" : String.join(",", keywords.subList(0, Math.min(5, keywords.size()))),
                contacts.isEmpty() ? "—" : String.join(",", contacts.stream().limit(5).toList()),
                sites.isEmpty() ? "—" : String.join(",", sites.stream().limit(5).toList()));
    }

    private static void appendText(StringBuilder sb, String text) {
        if (text != null && !text.isBlank()) {
            sb.append(text.trim()).append('\n');
        }
    }

    private static void tallyKeywords(String text, Map<String, Integer> freq) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (String token : text.split("[\\s,，。；;！!？?、]+")) {
            String t = token.trim();
            if (t.length() < 2 || t.length() > 12) {
                continue;
            }
            freq.merge(t, 1, Integer::sum);
        }
    }

    private static void extractContacts(String text, Set<String> out) {
        if (text == null) {
            return;
        }
        Matcher m = CONTACT_PATTERN.matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
    }

    private static void extractSites(String text, Set<String> out) {
        if (text == null) {
            return;
        }
        Matcher m = SITE_PATTERN.matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
    }
}
