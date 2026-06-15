package org.myitcode.antifraud_web.service.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.IntegrationsConfig;
import org.myitcode.antifraud_web.entity.FraudIntelItemEntity;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.repository.FraudIntelItemRepository;
import org.myitcode.antifraud_web.service.RagService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class FraudIntelAutomationService {

    public record CollectionRunResult(int fetched, int inserted, int duplicates, int autoPushed, int pendingReview, int failed) {}

    private static final Pattern TITLE_PATTERN = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern HREF_PATTERN = Pattern.compile("(?is)href\\s*=\\s*[\"']([^\"'#]+)[\"']");
    private static final Pattern SCRIPT_STYLE_PATTERN = Pattern.compile("(?is)<(script|style|noscript)[^>]*>.*?</\\1>");
    private static final Pattern TAG_PATTERN = Pattern.compile("(?is)<[^>]+>");
    private static final Pattern URL_PATTERN = Pattern.compile("(?i)https?://[a-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]+");
    private static final Pattern PHONE_PATTERN = Pattern.compile("(?<!\\d)(?:\\+?86[- ]?)?1[3-9]\\d{9}(?!\\d)|(?<!\\d)\\d{3,4}[- ]?\\d{7,8}(?!\\d)");

    private final RestTemplate restTemplate;
    private final IntegrationsConfig integrationsConfig;
    private final FraudIntelItemRepository itemRepository;
    private final RagService ragService;
    private final ObjectMapper objectMapper;

    @Scheduled(cron = "${integrations.rag.auto-intel.cron:0 0 3 * * ?}")
    public void scheduledCollect() {
        IntegrationsConfig.AutoIntel cfg = autoIntelConfig();
        if (cfg == null || !cfg.isEnabled()) {
            return;
        }
        try {
            CollectionRunResult result = collectOnce();
            log.info("自动反诈情报采集完成: {}", result);
        } catch (Exception e) {
            log.warn("自动反诈情报采集失败: {}", e.toString());
        }
    }

    public CollectionRunResult collectOnce() {
        IntegrationsConfig.AutoIntel cfg = autoIntelConfig();
        List<IntegrationsConfig.IntelSource> sources = configuredSources(cfg);
        int fetched = 0;
        int inserted = 0;
        int duplicates = 0;
        int autoPushed = 0;
        int pendingReview = 0;
        int failed = 0;
        int maxItems = Math.max(1, cfg.getMaxItemsPerRun());

        for (IntegrationsConfig.IntelSource source : sources) {
            if (source == null || source.getUrl() == null || source.getUrl().isBlank()) {
                continue;
            }
            List<String> urls = discoverCandidateUrls(source, maxItems - fetched);
            for (String url : urls) {
                if (fetched >= maxItems) {
                    break;
                }
                fetched++;
                try {
                    Optional<FraudIntelItemEntity> itemOpt = fetchAndProcess(source, url);
                    if (itemOpt.isEmpty()) {
                        failed++;
                        continue;
                    }
                    FraudIntelItemEntity item = itemOpt.get();
                    if (itemRepository.findByDedupHash(item.getDedupHash()).isPresent()) {
                        duplicates++;
                        continue;
                    }
                    decideAndMaybePush(item, cfg);
                    itemRepository.save(item);
                    inserted++;
                    if (Boolean.TRUE.equals(item.getRagPushed())) {
                        autoPushed++;
                    }
                    if ("PENDING_REVIEW".equals(item.getReviewStatus())) {
                        pendingReview++;
                    }
                } catch (Exception e) {
                    failed++;
                    log.warn("采集情报失败 source={} url={} err={}", source.getName(), url, e.toString());
                }
            }
        }
        return new CollectionRunResult(fetched, inserted, duplicates, autoPushed, pendingReview, failed);
    }

    public Page<FraudIntelItemEntity> list(String status, int page, int size) {
        PageRequest pr = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100));
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) {
            return itemRepository.findAllByOrderByFetchedAtDesc(pr);
        }
        return itemRepository.findByReviewStatusOrderByImpactScoreDescFetchedAtDesc(status.trim().toUpperCase(Locale.ROOT), pr);
    }

    public FraudIntelItemEntity approveAndPush(Long id, String reviewerId, String note) {
        FraudIntelItemEntity item = itemRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "情报不存在: " + id));
        String resp = pushToRag(item);
        item.setRagPushed(true);
        item.setRagResponse(resp);
        item.setReviewStatus("APPROVED");
        item.setReviewerId(reviewerId);
        item.setReviewNote(note);
        item.setReviewedAt(LocalDateTime.now());
        return itemRepository.save(item);
    }

    public FraudIntelItemEntity reject(Long id, String reviewerId, String note) {
        FraudIntelItemEntity item = itemRepository.findById(id)
                .orElseThrow(() -> new BusinessException(BusinessException.NOT_FOUND, "情报不存在: " + id));
        item.setReviewStatus("REJECTED");
        item.setReviewerId(reviewerId);
        item.setReviewNote(note);
        item.setReviewedAt(LocalDateTime.now());
        return itemRepository.save(item);
    }

    private Optional<FraudIntelItemEntity> fetchAndProcess(IntegrationsConfig.IntelSource source, String url) {
        String html = fetchText(url);
        if (html == null || html.isBlank()) {
            return Optional.empty();
        }
        String title = extractTitle(html);
        String content = normalizeHtmlToText(html);
        if (content.length() < 120) {
            return Optional.empty();
        }
        String summary = summarize(content);
        String fraudType = classifyFraudType(title + "\n" + content);
        List<String> tags = buildTags(title, content, fraudType);
        Map<String, Object> indicators = extractIndicators(content);
        double trust = normalize01(source.getTrustScore() <= 0 ? 0.8 : source.getTrustScore());
        double quality = scoreQuality(title, content, tags, indicators, trust);
        double impact = scoreImpact(title, content, fraudType, tags, indicators);
        String canonicalUrl = canonicalize(url);
        String dedupHash = sha256(canonicalUrl + "\n" + title + "\n" + content.substring(0, Math.min(600, content.length())));

        return Optional.of(FraudIntelItemEntity.builder()
                .sourceName(source.getName())
                .sourceType(source.getType())
                .sourceUrl(url)
                .canonicalUrl(canonicalUrl)
                .title(limit(title, 512))
                .content(content)
                .summary(summary)
                .fraudType(fraudType)
                .tagsJson(toJson(tags))
                .indicatorsJson(toJson(indicators))
                .sourceTrustScore(trust)
                .qualityScore(quality)
                .impactScore(impact)
                .dedupHash(dedupHash)
                .fetchedAt(LocalDateTime.now())
                .processedAt(LocalDateTime.now())
                .ragPushed(false)
                .build());
    }

    private void decideAndMaybePush(FraudIntelItemEntity item, IntegrationsConfig.AutoIntel cfg) {
        double q = item.getQualityScore() == null ? 0.0 : item.getQualityScore();
        double impact = item.getImpactScore() == null ? 0.0 : item.getImpactScore();
        if (q < cfg.getMinQualityScore()) {
            item.setReviewStatus("PENDING_REVIEW");
            item.setAutoDecisionReason("质量分低于自动入库阈值，需要人工复核。");
            return;
        }
        if (impact >= cfg.getManualReviewImpactThreshold()) {
            item.setReviewStatus("PENDING_REVIEW");
            item.setAutoDecisionReason("高影响情报，需要人工复核后再入库。");
            return;
        }
        if (!cfg.isAutoPushLowRisk()) {
            item.setReviewStatus("PENDING_REVIEW");
            item.setAutoDecisionReason("低风险自动入库开关关闭。");
            return;
        }
        try {
            String resp = pushToRag(item);
            item.setRagPushed(true);
            item.setRagResponse(resp);
            item.setReviewStatus("AUTO_INGESTED");
            item.setAutoDecisionReason("可信来源、质量达标且影响分未超过人工复核阈值，已自动入库。");
        } catch (Exception e) {
            item.setReviewStatus("PENDING_REVIEW");
            item.setAutoDecisionReason("符合自动入库条件，但推送 RAG 失败，已转人工复核：" + e.getMessage());
        }
    }

    private String pushToRag(FraudIntelItemEntity item) {
        Map<String, Object> data = new HashMap<>();
        data.put("current_query", buildRagQuery(item));
        data.put("current_response", buildRagResponse(item));
        data.put("risk_score", item.getImpactScore());
        data.put("risk_level", item.getImpactScore() != null && item.getImpactScore() >= 0.72 ? "HIGH" : "MEDIUM");
        data.put("next_action", item.getImpactScore() != null && item.getImpactScore() >= 0.72 ? "MANUAL_REVIEW" : "ALERT");
        data.put("source_type", "AUTO_FRAUD_INTEL");
        data.put("source_url", item.getSourceUrl());
        data.put("fraud_type", item.getFraudType());
        data.put("tags", item.getTagsJson());
        data.put("indicators", item.getIndicatorsJson());
        return ragService.pushCaseUpdate("AUTO_FRAUD_INTEL", List.of(data));
    }

    private String buildRagQuery(FraudIntelItemEntity item) {
        return "自动采集反诈情报：" + nullToEmpty(item.getTitle()) + "\n来源：" + nullToEmpty(item.getSourceUrl());
    }

    private String buildRagResponse(FraudIntelItemEntity item) {
        return "诈骗类型：" + nullToEmpty(item.getFraudType())
                + "\n摘要：" + nullToEmpty(item.getSummary())
                + "\n标签：" + nullToEmpty(item.getTagsJson())
                + "\n指标：" + nullToEmpty(item.getIndicatorsJson())
                + "\n来源：" + nullToEmpty(item.getSourceUrl());
    }

    private List<String> discoverCandidateUrls(IntegrationsConfig.IntelSource source, int max) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String base = source.getUrl();
        out.add(base);
        if (max <= 1) {
            return new ArrayList<>(out);
        }
        try {
            String html = fetchText(base);
            if (html == null || html.isBlank()) {
                return new ArrayList<>(out);
            }
            Matcher matcher = HREF_PATTERN.matcher(html);
            URI baseUri = URI.create(base);
            while (matcher.find() && out.size() < max) {
                String href = matcher.group(1);
                String abs = resolveUrl(baseUri, href);
                if (abs == null || shouldSkipUrl(abs)) {
                    continue;
                }
                if (isRelevantUrl(abs) && sameHostOrTrusted(baseUri, abs)) {
                    out.add(abs);
                }
            }
        } catch (Exception e) {
            log.debug("发现候选 URL 失败: {} {}", base, e.toString());
        }
        return new ArrayList<>(out);
    }

    private String fetchText(String url) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("User-Agent", "ATF-FraudIntelBot/1.0 (+antifraud educational crawler)");
        ResponseEntity<String> resp = restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), String.class);
        if (!resp.getStatusCode().is2xxSuccessful()) {
            return null;
        }
        return resp.getBody();
    }

    private static String normalizeHtmlToText(String html) {
        String noScript = SCRIPT_STYLE_PATTERN.matcher(html == null ? "" : html).replaceAll(" ");
        String withBreaks = noScript
                .replaceAll("(?i)</p>|<br\\s*/?>|</div>|</li>|</h[1-6]>", "\n")
                .replaceAll("(?i)<li[^>]*>", "\n- ");
        String stripped = TAG_PATTERN.matcher(withBreaks).replaceAll(" ");
        String decoded = HtmlUtils.htmlUnescape(stripped);
        return decoded.replace('\u00a0', ' ')
                .replaceAll("[ \\t\\x0B\\f\\r]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private static String extractTitle(String html) {
        Matcher m = TITLE_PATTERN.matcher(html == null ? "" : html);
        if (m.find()) {
            String title = HtmlUtils.htmlUnescape(TAG_PATTERN.matcher(m.group(1)).replaceAll(" ")).trim();
            if (!title.isBlank()) {
                return title.replaceAll("\\s+", " ");
            }
        }
        return "未命名反诈情报";
    }

    private static String summarize(String content) {
        String s = content == null ? "" : content.replaceAll("\\s+", " ").trim();
        return limit(s, 700);
    }

    private static String classifyFraudType(String text) {
        String t = lower(text);
        if (containsAny(t, "刷单", "返利", "点赞", "兼职")) return "刷单返利";
        if (containsAny(t, "投资", "理财", "股票", "虚拟币", "crypto", "investment")) return "虚假投资理财";
        if (containsAny(t, "贷款", "征信", "额度", "无抵押", "loan", "credit")) return "贷款征信";
        if (containsAny(t, "公检法", "警察", "法院", "检察院", "安全账户")) return "冒充公检法";
        if (containsAny(t, "客服", "物流", "快递", "退费", "退款", "退改签")) return "冒充客服/退改签";
        if (containsAny(t, "钓鱼", "phishing", "假网站", "链接", "二维码")) return "钓鱼网站/短信";
        if (containsAny(t, "ai", "deepfake", "换脸", "拟声", "语音合成")) return "AI合成/深度伪造";
        if (containsAny(t, "婚恋", "交友", "杀猪盘", "romance")) return "婚恋交友";
        if (containsAny(t, "游戏", "账号", "装备", "代练")) return "网络游戏交易";
        if (containsAny(t, "冒充领导", "熟人", "亲友")) return "冒充熟人领导";
        return "综合诈骗预警";
    }

    private static List<String> buildTags(String title, String content, String fraudType) {
        LinkedHashSet<String> tags = new LinkedHashSet<>();
        tags.add(fraudType);
        String t = lower(title + "\n" + content);
        for (String kw : List.of("转账", "验证码", "银行卡", "二维码", "链接", "app", "账号", "高收益", "保证金",
                "贷款", "刷单", "投资", "退款", "冒充", "公检法", "杀猪盘", "phishing", "crypto", "deepfake")) {
            if (t.contains(kw.toLowerCase(Locale.ROOT))) {
                tags.add(kw);
            }
        }
        return new ArrayList<>(tags);
    }

    private static Map<String, Object> extractIndicators(String content) {
        Map<String, Object> out = new HashMap<>();
        out.put("urls", findUnique(URL_PATTERN, content, 10));
        out.put("phones", findUnique(PHONE_PATTERN, content, 10));
        return out;
    }

    private static List<String> findUnique(Pattern pattern, String text, int max) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        Matcher m = pattern.matcher(text == null ? "" : text);
        while (m.find() && out.size() < max) {
            out.add(m.group());
        }
        return new ArrayList<>(out);
    }

    private static double scoreQuality(String title, String content, List<String> tags, Map<String, Object> indicators, double trust) {
        double lengthScore = Math.min(1.0, Math.max(0.0, content.length() / 2500.0));
        double keywordScore = Math.min(1.0, tags.size() / 8.0);
        double titleScore = title == null || title.isBlank() || "未命名反诈情报".equals(title) ? 0.2 : 1.0;
        double indicatorScore = indicators.values().stream()
                .filter(v -> v instanceof List<?> list && !list.isEmpty())
                .count() > 0 ? 1.0 : 0.4;
        return round2(normalize01(trust * 0.45 + lengthScore * 0.20 + keywordScore * 0.20 + titleScore * 0.10 + indicatorScore * 0.05));
    }

    private static double scoreImpact(String title, String content, String fraudType, List<String> tags, Map<String, Object> indicators) {
        String t = lower(title + "\n" + content);
        double score = 0.28;
        if (!"综合诈骗预警".equals(fraudType)) score += 0.12;
        if (containsAny(t, "高发", "新型", "最新", "紧急", "预警", "大量", "跨境", "ai", "deepfake")) score += 0.18;
        if (containsAny(t, "转账", "汇款", "银行卡", "验证码", "安全账户", "投资", "贷款")) score += 0.18;
        if (tags.size() >= 6) score += 0.08;
        if (indicators.values().stream().anyMatch(v -> v instanceof List<?> list && !list.isEmpty())) score += 0.08;
        return round2(normalize01(score));
    }

    private IntegrationsConfig.AutoIntel autoIntelConfig() {
        IntegrationsConfig.Rag rag = integrationsConfig.getRag();
        return rag == null ? new IntegrationsConfig.AutoIntel() : rag.getAutoIntel();
    }

    private static List<IntegrationsConfig.IntelSource> configuredSources(IntegrationsConfig.AutoIntel cfg) {
        if (cfg != null && cfg.getSources() != null && !cfg.getSources().isEmpty()) {
            return cfg.getSources();
        }
        return List.of();
    }

    private static String resolveUrl(URI baseUri, String href) {
        try {
            return baseUri.resolve(href).toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean sameHostOrTrusted(URI base, String abs) {
        try {
            URI u = URI.create(abs);
            return u.getHost() != null && base.getHost() != null && u.getHost().equalsIgnoreCase(base.getHost());
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isRelevantUrl(String url) {
        String u = lower(url);
        return containsAny(u, "fraud", "scam", "phishing", "alert", "consumer", "annualreport", "诈骗", "反诈", "预警", "电信", "网络");
    }

    private static boolean shouldSkipUrl(String url) {
        String u = lower(url);
        return u.endsWith(".jpg") || u.endsWith(".png") || u.endsWith(".gif") || u.endsWith(".zip")
                || u.endsWith(".rar") || u.endsWith(".mp4") || u.endsWith(".pdf") || u.startsWith("mailto:");
    }

    private static String canonicalize(String url) {
        try {
            return UriComponentsBuilder.fromUriString(url).replaceQuery(null).fragment(null).build().toUriString();
        } catch (Exception e) {
            return url;
        }
    }

    private static boolean containsAny(String text, String... words) {
        for (String w : words) {
            if (text.contains(lower(w))) {
                return true;
            }
        }
        return false;
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private String toJson(Object v) {
        try {
            return objectMapper.writeValueAsString(v);
        } catch (JsonProcessingException e) {
            return "null";
        }
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(s.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(dig);
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private static double normalize01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String limit(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
