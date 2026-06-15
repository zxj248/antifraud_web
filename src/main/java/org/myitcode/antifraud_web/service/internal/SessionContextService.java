package org.myitcode.antifraud_web.service.internal;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.dto.model.LongTermMemory;
import org.myitcode.antifraud_web.dto.req.FraudRequest;
import org.myitcode.antifraud_web.dto.resp.FraudResponse;
import org.myitcode.antifraud_web.dto.state.SessionState;
import org.myitcode.antifraud_web.entity.LongTermMemoryEntity;
import org.myitcode.antifraud_web.repository.LongTermMemoryRepository;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * 会话上下文服务 (最终完全体 - 增强版)
 * 职责：
 * 1. 基于 Redis JSON 管理用户会话状态（手动序列化，解决泛型擦除和二进制存储问题）
 * 2. 使用 "用户专属 Set" 优化方案，解决会话列表查询的性能瓶颈 (O(1))
 * 3. 使用 MySQL 持久化 "长期记忆"，并增加了异常兜底和截断逻辑
 */
@Slf4j
@Component
@RequiredArgsConstructor // 使用 Lombok 自动生成构造函数，替代手动编写
public class SessionContextService {

    // ✅ 修改：使用 String RedisTemplate，手动处理 JSON，避免 JDK 序列化问题
    private final RedisTemplate<String, String> redisTemplate;
    private final LongTermMemoryRepository longTermMemoryRepository;
    private final LongTermMemoryLoadService longTermMemoryLoadService;
    private final TextEmbeddingService textEmbeddingService;
    private final MonthlyProfileSnapshotService monthlyProfileSnapshotService;
    private final ObjectMapper objectMapper;
    // 限制会话内对话历史条数，防止 Redis key 无限增长
    private static final int MAX_CONVERSATION_HISTORY_SIZE = 30;
    // 限制会话内图片历史条数，防止 Redis key 无限增长
    private static final int MAX_IMAGE_HISTORY_SIZE = 10;
    // 单张图片 Base64 最大长度（约 1MB），避免 Redis 过大
    // 200KB 在部分截图场景会导致前端只能显示“半张图”
    private static final int MAX_IMAGE_BASE64_LEN = 1_000_000;
    // 限制会话内音频历史条数，防止 Redis key 无限增长（音频更大，保存更少）
    private static final int MAX_AUDIO_HISTORY_SIZE = 5;
    // 单段音频 Base64 最大字符数（Base64 约 4/3 膨胀；2_500_000 约对应 1.8MB 原始音频），避免 Redis 过大
    private static final int MAX_AUDIO_BASE64_LEN = 2_500_000;

    /**
     * 会话历史里 [MODEL] 行中 suggestion 片段上限（与 {@link org.myitcode.antifraud_web.service.impl.AntiFraudServiceImpl} 侧展示上限同量级）。
     * 原先 200 会导致 SAFE 路径下「输入+模型」合并稿被截断，前端历史只显示一小半。
     */
    private static final int MAX_HISTORY_MODEL_SNIPPET_CHARS = 50_000;

    /** 会话列表 preview 最大字符（UTF-16 码元）；过短会导致长句/长 OCR 在列表里像「只有一半」 */
    private static final int MAX_SESSION_LIST_PREVIEW_CHARS = 800;

    // Redis Key 前缀
    private static final String SESSION_PREFIX = "fraud:session:";
    private static final String ACTIVE_SESSIONS_KEY = "fraud:active_sessions:list";
    private static final String USER_SESSIONS_PREFIX = "fraud:user:%s:sessions";
    private static final long SESSION_TTL_MINUTES = 30;
    private static final long RAG_DEDUP_TTL_MINUTES = 5;

    /**
     * 获取会话状态
     * ✅ 核心修复：手动反序列化 JSON 字符串
     */
    public SessionState getSessionState(String sessionId) {
        if (sessionId == null || sessionId.trim().isEmpty()) {
            log.warn("【无效参数】尝试获取会话状态，但 sessionId 为空");
            return null;
        }

        String key = SESSION_PREFIX + sessionId;
        String json = redisTemplate.opsForValue().get(key);
        if (json != null && !json.isEmpty()) {
            try {
                SessionState state = objectMapper.readValue(json, SessionState.class);
                // 刷新过期时间
                redisTemplate.expire(key, SESSION_TTL_MINUTES, TimeUnit.MINUTES);
                return state;
            } catch (JsonProcessingException e) {
                log.error("【严重】会话状态反序列化失败，Key: {}", key, e);
                // 可选：删除损坏的 Key，防止一直报错
                redisTemplate.delete(key);
                return null;
            }
        }
        return null;
    }

    /**
     * 加载或创建会话状态
     * 如果是新会话，需要从 MySQL 预加载长期记忆
     */
    public SessionState loadOrCreateSessionState(String sessionId) {
        SessionState state = getSessionState(sessionId);
        if (state == null) {
            log.info("Redis 中未找到会话，创建新会话: {}", sessionId);
            state = new SessionState();
            state.setSessionId(sessionId);
            // 初始化空的记忆列表，防止 NPE
            state.setLongTermMemories(new ArrayList<>());
            // 初始保存
            saveSessionState(sessionId, state);
        }
        return state;
    }

    /**
     * 保存会话状态
     * 双写机制：同时更新 "全局列表" 和 "用户专属列表"
     */
    public void saveSessionState(String sessionId, SessionState state) {
        if (sessionId == null || state == null) {
            log.warn("【无效参数】无法保存会话，sessionId 或 state 为空");
            return;
        }

        String key = SESSION_PREFIX + sessionId;
        try {
            // 1. 存入 Redis，手动序列化为 JSON
            String json = objectMapper.writeValueAsString(state);
            redisTemplate.opsForValue().set(key, json, SESSION_TTL_MINUTES, TimeUnit.MINUTES);

            // 2. 更新全局活跃列表
            redisTemplate.opsForSet().add(ACTIVE_SESSIONS_KEY, sessionId);
            redisTemplate.expire(ACTIVE_SESSIONS_KEY, SESSION_TTL_MINUTES, TimeUnit.MINUTES);

            // 3. 如果 userId 不为空，更新用户专属列表
            if (state.getUserId() != null && !state.getUserId().trim().isEmpty()) {
                String userSessionKey = String.format(USER_SESSIONS_PREFIX, state.getUserId());
                redisTemplate.opsForSet().add(userSessionKey, sessionId);
                redisTemplate.expire(userSessionKey, SESSION_TTL_MINUTES, TimeUnit.MINUTES);
            }
        } catch (Exception e) {
            log.error("【警告】会话保存到 Redis 失败，将仅保留内存状态（如果有的话），会话ID: {}", sessionId, e);
        }
    }

    // ================= 长期记忆持久化功能 (增强版) =================

    /**
     * 分层加载用户的长期记忆（近期全量 + 每月代表 + 高影响关键节点），并注入月度基线对比信息。
     */
    public void loadUserLongTermMemories(SessionState state) {
        if (state == null || state.getUserId() == null || state.getUserId().trim().isEmpty()) {
            log.warn("无法加载长期记忆：SessionState 或 userId 为空");
            return;
        }
        String userId = state.getUserId();
        try {
            LongTermMemoryLoadService.MemoryLoadResult loaded = longTermMemoryLoadService.loadForSession(userId);
            state.setLongTermMemories(new ArrayList<>(loaded.memories()));
            loaded.profileDriftWarning().ifPresent(state::setProfileDriftWarning);
            state.setProfileBaselineHints(new ArrayList<>(monthlyProfileSnapshotService.buildProfileBaselineHints(userId)));
            log.debug("✅ 用户 {} 分层加载长期记忆 {} 条，基线提示 {} 条",
                    userId, loaded.memories().size(), state.getProfileBaselineHints().size());
        } catch (Exception e) {
            log.error("【严重】加载用户长期记忆时发生数据库错误，用户ID: {}", userId, e);
            state.setLongTermMemories(new ArrayList<>());
            state.setProfileBaselineHints(new ArrayList<>());
        }
    }

    /**
     * 【核心修改】记录长期记忆
     * 职责：写入 MySQL（持久化）
     */
    @Transactional
    public void addLongTermMemory(String userId, String eventType, String summary, Double score) {
        addLongTermMemory(userId, null, eventType, summary, null, score);
    }

    @Transactional
    public void addLongTermMemory(String userId, String deviceId, String eventType, String summary, Double score) {
        addLongTermMemory(userId, deviceId, eventType, summary, null, score);
    }

    @Transactional
    public void addLongTermMemory(String userId, String deviceId, String eventType, String summary, String detailText, Double score) {
        try {
            String shortSummary = truncate(summary, 500);
            String detail = detailText != null && !detailText.isBlank() ? truncate(detailText, 4000) : shortSummary;
            String embedSource = (detail != null ? detail : "") + " " + (shortSummary != null ? shortSummary : "");
            LongTermMemoryEntity entity = LongTermMemoryEntity.builder()
                    .userId(userId)
                    .deviceId(deviceId != null && !deviceId.isBlank() ? deviceId.trim() : null)
                    .eventType(eventType)
                    .summary(shortSummary)
                    .detailText(detail)
                    .embeddingJson(textEmbeddingService.embedToJson(embedSource.trim()))
                    .impactScore(score)
                    .eventTimestamp(LocalDateTime.now())
                    .build();
            longTermMemoryRepository.save(entity);
            log.info("✅ 长期记忆已持久化到 MySQL: userId={}, type={}", userId, eventType);
        } catch (Exception e) {
            log.error("【持久化失败-致命】无法将长期记忆写入数据库，用户: {}, 事件: {}", userId, eventType, e);
            throw e;
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    // ================= 查询会话记录功能 (性能大优化) =================

    /**
     * 【优化版】查询指定用户的所有活跃会话 ID
     * 性能提升：直接查询用户专属 Set，时间复杂度 O(1)
     */
    public List<String> listActiveSessionIdsForUser(String targetUserId) {
        String userSessionKey = String.format(USER_SESSIONS_PREFIX, targetUserId);
        Set<String> members = redisTemplate.opsForSet().members(userSessionKey);
        if (members != null) {
            return new ArrayList<>(members);
        }
        return List.of();
    }

    /**
     * 查询会话详情（带用户校验）
     */
    public SessionState getSessionDetail(String sessionId, String userId) {
        String key = SESSION_PREFIX + sessionId;
        String json = redisTemplate.opsForValue().get(key);
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            SessionState state = objectMapper.readValue(json, SessionState.class);

            // 1. 【核心校验】检查会话中的 userId 是否与请求参数一致
            if (userId != null && !userId.equals(state.getUserId())) {
                log.warn("⚠️ 越权访问拦截：用户 {} 尝试访问属于用户 {} 的会话 {}", userId, state.getUserId(), sessionId);
                return null;
            }

            // 2. 刷新过期时间
            redisTemplate.expire(key, SESSION_TTL_MINUTES, TimeUnit.MINUTES);
            return state;
        } catch (JsonProcessingException e) {
            log.error("【严重】会话详情反序列化失败: {}", sessionId, e);
            return null;
        }
    }

    /**
     * RAG 更新去重：同一用户在短时间内重复提交相同 query 时只推送一次。
     * 返回 true 表示允许推送；false 表示命中去重应跳过。
     */
    public boolean shouldPushRagUpdate(String userId, Object currentQuery) {
        if (userId == null || userId.isBlank() || currentQuery == null) return true;
        String q = String.valueOf(currentQuery).trim();
        if (q.isEmpty()) return true;
        String hash = sha256Hex(q);
        String key = "fraud:rag:dedup:" + userId + ":" + hash;
        Boolean ok = redisTemplate.opsForValue().setIfAbsent(key, "1", RAG_DEDUP_TTL_MINUTES, TimeUnit.MINUTES);
        return ok == null || ok;
    }

    private static String sha256Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            // 兜底：hash 失败时不去重
            return UUID.randomUUID().toString().replace("-", "");
        }
    }

    /**
     * 更新会话历史记录
     * ✅ 修复：将 setLastRequestType 改为 setRequestType 以匹配 DTO
     */
    public void updateConversationHistory(SessionState state, FraudRequest request, String inputText, String sessionId) {
        updateConversationHistory(state, request, inputText, null, null, sessionId);
    }

    /**
     * 更新会话历史记录（增强版：同时记录模型输出/风险分等关键信息）
     */
    public void updateConversationHistory(
            SessionState state,
            FraudRequest request,
            String inputText,
            FraudResponse response,
            Double dynamicScore,
            String sessionId
    ) {
        updateConversationHistory(state, request, inputText, response, dynamicScore, null, sessionId);
    }

    /**
     * 更新会话历史记录（增强版：可携带图片 Base64）
     */
    public void updateConversationHistory(
            SessionState state,
            FraudRequest request,
            String inputText,
            FraudResponse response,
            Double dynamicScore,
            String imageBase64,
            String sessionId
    ) {
        updateConversationHistory(state, request, inputText, response, dynamicScore, imageBase64, null, null, sessionId);
    }

    /**
     * 更新会话历史记录（增强版：可携带图片/音频 Base64）
     */
    public void updateConversationHistory(
            SessionState state,
            FraudRequest request,
            String inputText,
            FraudResponse response,
            Double dynamicScore,
            String imageBase64,
            String audioBase64,
            String audioMimeType,
            String sessionId
    ) {
        try {
            // 1. 更新最后交互时间 (使用 long 时间戳)
            state.setLastInteractionTime(System.currentTimeMillis());

            // 2. 更新会话状态中的其他元数据
            if (request != null) {
                // ✅ 这里修改了：假设 SessionState 中字段名为 requestType
                state.setRequestType(request.getSourceType());
                state.setDeviceId(request.getDeviceId());
            }

            // 3. 写入会话对话历史（之前这里漏写，导致“历史会话”不增长）
            if (state.getConversationHistory() == null) {
                state.setConversationHistory(new ArrayList<>());
            }
            if (inputText != null && !inputText.isBlank()) {
                String normalized = inputText.trim();
                state.getConversationHistory().add(normalized);
            }
            // 合并客户端上传的上下文历史（可选：只取最后几条）
            if (request != null && request.getContextHistory() != null && !request.getContextHistory().isEmpty()) {
                for (String h : request.getContextHistory()) {
                    if (h != null && !h.isBlank()) {
                        state.getConversationHistory().add(h.trim());
                    }
                }
            }

            // 3.0 图片历史：仅保存轻量引用，避免 Redis 保存大块 Base64
            if (imageBase64 != null && !imageBase64.isBlank()) {
                if (state.getImageMediaRefs() == null) {
                    state.setImageMediaRefs(new ArrayList<>());
                }
                String b64 = imageBase64.trim();
                if (b64.length() > MAX_IMAGE_BASE64_LEN) {
                    log.warn("图片 Base64 过大（{}），仅保存媒体引用", b64.length());
                }
                state.getImageMediaRefs().add(buildMediaRef("image", b64));
                if (state.getImageMediaRefs().size() > MAX_IMAGE_HISTORY_SIZE) {
                    int from = Math.max(0, state.getImageMediaRefs().size() - MAX_IMAGE_HISTORY_SIZE);
                    state.setImageMediaRefs(new ArrayList<>(state.getImageMediaRefs().subList(from, state.getImageMediaRefs().size())));
                }
                // 同时在文本历史里留一个占位，便于前端按消息流展示
                state.getConversationHistory().add("[IMAGE]");
            }

            // 3.0.1 音频历史：仅保存轻量引用，避免 Redis 保存大块 Base64
            if (audioBase64 != null && !audioBase64.isBlank()) {
                if (state.getAudioMediaRefs() == null) {
                    state.setAudioMediaRefs(new ArrayList<>());
                }
                if (state.getAudioMimeTypeHistory() == null) {
                    state.setAudioMimeTypeHistory(new ArrayList<>());
                }
                String b64 = audioBase64.trim();
                if (b64.length() > MAX_AUDIO_BASE64_LEN) {
                    log.warn("音频 Base64 过大（{}），仅保存媒体引用", b64.length());
                }
                state.getAudioMediaRefs().add(buildMediaRef("audio", b64));
                String mt = (audioMimeType == null || audioMimeType.isBlank()) ? "audio/*" : audioMimeType.trim();
                state.getAudioMimeTypeHistory().add(mt);
                if (state.getAudioMediaRefs().size() > MAX_AUDIO_HISTORY_SIZE) {
                    int from = Math.max(0, state.getAudioMediaRefs().size() - MAX_AUDIO_HISTORY_SIZE);
                    state.setAudioMediaRefs(new ArrayList<>(state.getAudioMediaRefs().subList(from, state.getAudioMediaRefs().size())));
                }
                if (state.getAudioMimeTypeHistory().size() > MAX_AUDIO_HISTORY_SIZE) {
                    int from = Math.max(0, state.getAudioMimeTypeHistory().size() - MAX_AUDIO_HISTORY_SIZE);
                    state.setAudioMimeTypeHistory(new ArrayList<>(state.getAudioMimeTypeHistory().subList(from, state.getAudioMimeTypeHistory().size())));
                }
                state.getConversationHistory().add("[AUDIO]");
            }

            // 3.1 追加模型输出摘要/风险分（避免过长：只取关键字段）
            if (response != null) {
                state.setLastRiskScore(dynamicScore);
                state.setLastRiskLevel(response.getRiskLevel());
                state.setLastNextAction(response.getNextAction());

                String riskLevel = response.getRiskLevel() == null ? "" : response.getRiskLevel();
                String nextAction = response.getNextAction() == null ? "" : response.getNextAction();
                String suggestion = response.getSuggestion() == null ? "" : response.getSuggestion().trim();
                if (suggestion.length() > MAX_HISTORY_MODEL_SNIPPET_CHARS) {
                    log.warn("模型建议过长（{}），写入会话历史已截断至前 {} 字符", suggestion.length(), MAX_HISTORY_MODEL_SNIPPET_CHARS);
                    suggestion = suggestion.substring(0, MAX_HISTORY_MODEL_SNIPPET_CHARS) + "…";
                }
                String scoreStr = dynamicScore == null ? "N/A" : String.format(Locale.ROOT, "%.2f", dynamicScore);
                String entry = String.format(Locale.ROOT,
                        "[MODEL] score=%s level=%s action=%s suggestion=%s",
                        scoreStr, riskLevel, nextAction, suggestion
                );
                state.getConversationHistory().add(entry);
            }

            // 截断到最近 MAX_CONVERSATION_HISTORY_SIZE 条
            List<String> history = state.getConversationHistory();
            if (history.size() > MAX_CONVERSATION_HISTORY_SIZE) {
                int from = Math.max(0, history.size() - MAX_CONVERSATION_HISTORY_SIZE);
                state.setConversationHistory(new ArrayList<>(history.subList(from, history.size())));
            }

            // 4. 将更新后的状态保存回 Redis
            saveSessionState(sessionId, state);
            log.debug("会话历史已更新: sessionId={}", sessionId);
        } catch (Exception e) {
            log.error("更新会话历史失败: sessionId={}", sessionId, e);
        }
    }

    /**
     * 返回“会话摘要列表”，用于前端会话列表展示（不只显示 sessionId）
     */
    public List<org.myitcode.antifraud_web.dto.resp.SessionSummaryResponse> listSessionSummariesForUser(String targetUserId) {
        List<String> sessionIds = listActiveSessionIdsForUser(targetUserId);
        if (sessionIds.isEmpty()) return List.of();

        List<org.myitcode.antifraud_web.dto.resp.SessionSummaryResponse> items = new ArrayList<>();
        for (String sessionId : sessionIds) {
            SessionState state = getSessionState(sessionId);
            if (state == null) continue;

            String preview = buildPreview(state);
            items.add(org.myitcode.antifraud_web.dto.resp.SessionSummaryResponse.builder()
                    .sessionId(sessionId)
                    .lastInteractionTime(state.getLastInteractionTime())
                    .preview(preview)
                    .lastRiskScore(state.getLastRiskScore())
                    .lastRiskLevel(state.getLastRiskLevel())
                    .lastNextAction(state.getLastNextAction())
                    .build());
        }

        items.sort(Comparator.comparingLong(org.myitcode.antifraud_web.dto.resp.SessionSummaryResponse::getLastInteractionTime).reversed());
        return items;
    }

    private String buildPreview(SessionState state) {
        List<String> h = state.getConversationHistory();
        if (h == null || h.isEmpty()) {
            return "(新会话)";
        }

        // 优先找“最后一句用户输入”（跳过 [MODEL]... 行），让列表更像标题
        String lastUserLine = null;
        String lastModelLine = null;
        for (int i = h.size() - 1; i >= 0; i--) {
            String line = h.get(i);
            if (line == null) continue;
            String t = line.trim().replace("\n", " ");
            if (t.isEmpty()) continue;
            if (t.startsWith("[MODEL]")) {
                if (lastModelLine == null) lastModelLine = t;
                continue;
            }
            lastUserLine = t;
            break;
        }

        String preview = lastUserLine != null ? lastUserLine : (lastModelLine != null ? lastModelLine : "(新会话)");

        // 兜底：如果还是空，显示一个短 sessionId，避免列表空白
        if (preview.isBlank()) {
            String sid = state.getSessionId() == null ? "" : state.getSessionId();
            preview = sid.length() > 8 ? ("会话 " + sid.substring(0, 8)) : "会话";
        }

        int max = MAX_SESSION_LIST_PREVIEW_CHARS;
        return preview.length() > max ? preview.substring(0, max) + "…" : preview;
    }

    private static String buildMediaRef(String type, String base64) {
        String b64 = base64 == null ? "" : base64.trim();
        return type + ":sha256:" + sha256Hex(b64).substring(0, 16) + ":chars:" + b64.length();
    }
}
