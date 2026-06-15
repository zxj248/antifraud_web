package org.myitcode.antifraud_web.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.dto.model.LongTermMemory;
import org.myitcode.antifraud_web.dto.model.AvSyncSegment;
import org.myitcode.antifraud_web.dto.model.VideoTimelineEvent;
import org.myitcode.antifraud_web.entity.RiskStrategyEntity;
import org.myitcode.antifraud_web.repository.RiskStrategyConfigRepository;
import org.myitcode.antifraud_web.dto.req.FraudRequest;
import org.myitcode.antifraud_web.dto.resp.FraudResponse;
import org.myitcode.antifraud_web.dto.resp.LongTermMemoryItemResponse;
import org.myitcode.antifraud_web.dto.state.SessionState;
import org.myitcode.antifraud_web.entity.AlertLogEntity;
import org.myitcode.antifraud_web.entity.DetectionLogEntity;
import org.myitcode.antifraud_web.repository.AlertLogRepository;
import org.myitcode.antifraud_web.repository.DetectionLogRepository;
import org.myitcode.antifraud_web.service.api.AntiFraudService;
import org.myitcode.antifraud_web.service.api.GuardianService;
import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.myitcode.antifraud_web.config.IntegrationsConfig;
import org.myitcode.antifraud_web.service.external.CnnPrescreenClient;
import org.myitcode.antifraud_web.service.external.ModelPredictionClient;
import org.myitcode.antifraud_web.service.internal.FraudETLService;
import org.myitcode.antifraud_web.service.internal.RiskDecisionEngine;
import org.myitcode.antifraud_web.service.internal.RiskScoringService;
import org.myitcode.antifraud_web.service.internal.RiskStrategyUserTypeResolver;
import org.myitcode.antifraud_web.service.internal.SessionContextService;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.util.SensitiveDataMasker;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.Executor;

@Slf4j
@Service
@RequiredArgsConstructor
public class AntiFraudServiceImpl implements AntiFraudService {

    private record StrategyPick(RiskStrategyEntity config, String appliedUserType) {
    }

    // --- 依赖注入 ---
    private final FraudETLService etlService;
    private final RiskScoringService scoringService;
    private final SessionContextService contextService;
    private final ModelPredictionClient predictionService;
    private final ObjectMapper objectMapper;
    private final DetectionLogRepository logRepository;
    private final RiskStrategyConfigRepository strategyConfigRepository;
    private final AlertLogRepository alertLogRepository;
    private final IntegrationsConfig integrationsConfig;
    private final AntifraudConfig antifraudConfig;
    private final GuardianService guardianService;
    private final CnnPrescreenClient cnnPrescreenClient;
    private final RiskDecisionEngine riskDecisionEngine;

    @Qualifier("ragTaskExecutor")
    private final Executor ragTaskExecutor;

    @Override
    public FraudResponse analyzeRisk(FraudRequest request) {
        // --- 1. 参数校验与预处理 ---
        if (request == null) {
            log.warn("[BusinessException] 请求参数为空");
            throw new BusinessException(400, "请求参数不能为空");
        }
        String sessionId = getValidSessionId(request);
        String userId = request.getUserId();
        String deviceId = request.getDeviceId();

        StrategyPick strategyPick = resolveRiskStrategy(request);
        RiskStrategyEntity config = strategyPick.config();
        String appliedStrategyUserType = strategyPick.appliedUserType();

        try {
            // --- 2. 上下文与记忆管理 ---
            SessionState state = contextService.loadOrCreateSessionState(sessionId);

            // 绑定用户并加载历史长期记忆
            if (userId != null && !userId.trim().isEmpty()) {
                if (state.getUserId() == null) {
                    state.setUserId(userId);
                    contextService.loadUserLongTermMemories(state);
                    log.debug("会话 [{}] 绑定用户 [{}] 并加载历史长期记忆", sessionId, userId);
                } else if (!state.getUserId().equals(userId)) {
                    // ⚠️ sessionId 串台：不能继续沿用旧会话（会把 accumulatedRiskScore/历史上下文带给新账号，导致“第一条就高分”）
                    log.warn("会话 [{}] 已绑定用户 [{}]，但请求来自 [{}]；已重置会话状态以防串台/劫持",
                            sessionId, state.getUserId(), userId);
                    SessionState fresh = new SessionState();
                    fresh.setSessionId(sessionId);
                    fresh.setUserId(userId);
                    fresh.setDeviceId(deviceId);
                    // 新会话从 0 开始；长期记忆按新 userId 重新加载
                    contextService.loadUserLongTermMemories(fresh);
                    contextService.saveSessionState(sessionId, fresh);
                    state = fresh;
                }
            }

            // --- 3. 数据清洗 (ETL) ---
            // ✅ 此处会自动包含 Deepfake 检测结果，因为 ETLService 已修改
            Map<String, Object> payload = etlService.extractAndTransform(
                    request,
                    state.getLongTermMemories(),
                    state.getProfileDriftWarning(),
                    state.getProfileBaselineHints());

            if (missingEffectiveMultimodalPayload(payload)) {
                log.warn("[BusinessException] sessionId: {}, 未检测到有效内容", sessionId);
                throw new BusinessException(400, "未检测到有效内容");
            }

            // --- 4. 可选：本地 TextCNN 初筛（正常话术可早退；疑似诈骗再调通用大模型最终研判）---
            if (shouldRunCnnPrescreen(payload)) {
                CnnPrescreenClient.CnnResult cr = cnnPrescreenClient.screenOrNull((String) payload.get("finalInputText"));
                if (cr != null && !cr.fraud()) {
                    FraudResponse cnnResp = buildCnnPrescreenSafeResponse(cr);
                    log.info("【CNN初筛】判定正常文本(score={})，跳过通用大模型研判", cr.score());
                    return runPostModelWorkflow(config, appliedStrategyUserType, request, state, sessionId, userId,
                            deviceId, payload, cnnResp,
                            cnnResp.getSuggestion(), cnnResp.getEvidence());
                }
                if (cr != null) {
                    log.info("【CNN初筛】疑似诈骗(score={})，继续调用通用大模型研判（model.api.predict-path）", cr.score());
                }
            }

            // --- 4a. 仅深伪、无人音/视频且无补充正文：直接返回 DF 分值，不调大模型研判 ---
            if (shouldSkipLlmForDfOnly(request, payload)) {
                FraudResponse dfOnly = buildDeepfakeOnlyFraudResponse(payload);
                log.info("【深伪直出】无人音/视频与有效补充文字，跳过通用大模型研判");
                return runPostModelWorkflow(config, appliedStrategyUserType, request, state, sessionId, userId,
                        deviceId, payload, dfOnly,
                        dfOnly.getSuggestion(), dfOnly.getEvidence());
            }

            // --- 4b. 通用大模型最终研判（ETL 已完成 ASR 转写 / OCR / 深伪等；此处将深伪分值追加进 user_input）---
            appendDeepfakeScoreLineToPayloadIfPresent(payload);
            String resultJson = predictionService.callPredictService(payload);
            FraudResponse response = parseModelResult(resultJson);
            log.info("🧾 通用大模型研判解析 | isFraud={} | level={} | conf={} | suggestion={}",
                    response.isFraud(),
                    response.getRiskLevel(),
                    response.getConfidence(),
                    SensitiveDataMasker.preview(response.getSuggestion(), 220));
            String modelSuggestion = response.getSuggestion();
            String modelEvidence = response.getEvidence();
            return runPostModelWorkflow(config, appliedStrategyUserType, request, state, sessionId, userId, deviceId,
                    payload, response,
                    modelSuggestion, modelEvidence);

        } catch (BusinessException e) {
            log.warn("[业务异常] sessionId: {}, userId: {}, 错误: {}", sessionId, userId, e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("反诈分析处理异常, sessionId: {}, userId: {}", sessionId, userId, e);
            return createSafeFallbackResponse("系统内部错误");
        }
    }

    private boolean shouldRunCnnPrescreen(Map<String, Object> payload) {
        IntegrationsConfig.Cnn cfg = integrationsConfig.getCnn();
        if (cfg == null || !cfg.isEnabled()) {
            return false;
        }
        // 人像/深伪：finalInputText 多为 ETL 占位说明，并非用户话术；TextCNN 不能代表图像/DF 结论
        if (isPortraitOrFacePrimedPipeline(payload)) {
            log.debug("【CNN初筛】跳过：人像或深伪通道（占位文本不走 TextCNN）");
            return false;
        }
        Object raw = payload == null ? null : payload.get("finalInputText");
        if (!(raw instanceof String)) {
            return false;
        }
        String t = ((String) raw).trim();
        if (t.length() < Math.max(1, cfg.getMinTextChars())) {
            return false;
        }
        if (t.startsWith("[无法识别") || t.startsWith("[识别服务") || t.startsWith("[服务异常")) {
            return false;
        }
        return true;
    }

    /**
     * 与 {@link FraudETLService} 人像分支对齐：存在人脸图或未 OCR 的肖像类说明时，不应把 finalInputText 交给 TextCNN。
     */
    private static boolean isPortraitOrFacePrimedPipeline(Map<String, Object> payload) {
        if (payload == null) {
            return false;
        }
        Object kind = payload.get("imageSemanticKind");
        if (kind == null) {
            kind = payload.get("image_semantic_kind");
        }
        if (kind != null && "PORTRAIT_LIKE".equalsIgnoreCase(String.valueOf(kind).trim())) {
            return true;
        }
        if (firstPayloadString(payload, "face_image_base64", "faceImageBase64") != null) {
            return true;
        }
        return false;
    }

    private static FraudResponse buildCnnPrescreenSafeResponse(CnnPrescreenClient.CnnResult cr) {
        String body = "【初筛·本地 TextCNN】判定为正常文本，未调用通用大模型分析。\n"
                + "CNN 诈骗类得分：" + String.format(Locale.ROOT, "%.4f", cr.score()) + "（越大越像诈骗话术）\n"
                + "标签：" + cr.label();
        return FraudResponse.builder()
                .isFraud(false)
                .riskLevel("SAFE")
                .nextAction("ALLOW")
                .confidence(Math.min(0.95, Math.max(0.08, 1.0 - cr.score())))
                .suggestion(body)
                .briefSummary("初筛无风险（本地 CNN），未调用通用大模型分析")
                .evidence("cnn_fraud_score=" + String.format(Locale.ROOT, "%.6f", cr.score()))
                .build();
    }

    /**
     * 大模型研判（或 CNN/深伪早退）之后共用的：切片、动态分、策略决策、RAG、会话历史、落库。
     */
    private FraudResponse runPostModelWorkflow(
            RiskStrategyEntity config,
            String appliedStrategyUserType,
            FraudRequest request,
            SessionState state,
            String sessionId,
            String userId,
            String deviceId,
            Map<String, Object> payload,
            FraudResponse response,
            String modelSuggestion,
            String modelEvidence
    ) {
        String inputTextForDisplay = (String) payload.get("finalInputText");
        attachInputAndModelSlices(response, payload, inputTextForDisplay, modelSuggestion);
        String composedDisplay = composeUserInputWithModelAnalysis(inputTextForDisplay, modelSuggestion);

        if (isModelParseError(response)) {
            response.setRiskLevel("UNKNOWN");
            response.setNextAction("MANUAL_REVIEW");
            response.setSuggestion("大模型返回解析失败，本次未给出安全放行结论，请人工复核或稍后重试。");
            response.setBriefSummary("大模型返回解析失败，需人工复核");
            response.setAnalysisDetail(!composedDisplay.isBlank() ? composedDisplay : response.getSuggestion());
            response.setDynamicRiskScore(0.0);
            response.setAccumulatedRiskScore(state != null ? state.getAccumulatedRiskScore() : 0.0);
            response.setLongTermMemoryWeight(scoringService.calculateLongTermMemoryWeight(state));
            response.setTriggerGuardianAlert(false);
            response.setGuardianNotified(false);
            attachDeepfakeMetadataFromPayload(response, payload);
            attachVideoTimelineFromPayload(response, payload);
            attachSemanticDriftFromPayload(response, payload);
            attachMultimodalPipelineTags(response, payload, request);
            contextService.updateConversationHistory(state, request, inputTextForDisplay, response, 0.0, sessionId);
            CompletableFuture.runAsync(() -> {
                try {
                    saveToDatabase(request, response, 0.0, sessionId, inputTextForDisplay, userId, deviceId, payload);
                } catch (Exception e) {
                    log.error("【异步任务】持久化任务发生未捕获异常", e);
                }
            }, ragTaskExecutor);
            response.setLongTermMemories(buildLongTermMemoryPreview(state));
            response.setSessionId(sessionId);
            return response;
        }

        double blockTh = normalizeStrategyThreshold0To1(config.getBlockThreshold());
        double alertTh = normalizeStrategyThreshold0To1(config.getAlertThreshold());

        boolean cnnSafe = isCnnPrescreenSafeResponse(response);
        double baseDynamic = cnnSafe
                ? scoringService.calculateStatelessScoreFromConfidence(response)
                : scoringService.calculateDynamicScore(response, state, request.getBehavioralContext());
        final double dynamicScore = cnnSafe
                ? Math.min(baseDynamic, Math.max(0.0, alertTh - 1e-6))
                : applyNarrativeTenPointFloor(baseDynamic, alertTh, blockTh, modelSuggestion, composedDisplay);
        populateStructuredModelFields(response, modelSuggestion, composedDisplay, dynamicScore);

        // CNN 初筛明确正常：强力降低会话累积分，避免历史状态“粘住”导致后续误报
        if (cnnSafe && state != null) {
            state.setAccumulatedRiskScore(Math.min(state.getAccumulatedRiskScore(), Math.max(0.0, alertTh * 0.45)));
        }
        scoringService.updateAccumulatedScore(state, dynamicScore);
        RiskDecisionEngine.Decision decision = riskDecisionEngine.decide(dynamicScore, alertTh, blockTh);
        boolean isHighRisk = decision.highRisk();
        boolean isMediumRisk = decision.mediumRisk();

        response.setRiskLevel(decision.riskLevel());
        response.setNextAction(decision.nextAction());
        if (isHighRisk) {
            response.setSuggestion(mergeSuggestion(decision.dispositionText(), composedDisplay));
            createAlertLog(userId, dynamicScore, "BLOCK", response.getSuggestion());
        } else if (isMediumRisk) {
            response.setSuggestion(mergeSuggestion(decision.dispositionText(), composedDisplay));
            createAlertLog(userId, dynamicScore, "ALERT", response.getSuggestion());
        } else {
            response.setSuggestion(!composedDisplay.isBlank() ? composedDisplay
                    : ((modelSuggestion != null && !modelSuggestion.isBlank()) ? modelSuggestion : "安全"));
        }

        appendSafeModelConsistencyFootnote(response);

        response.setDynamicRiskScore(dynamicScore);
        response.setAccumulatedRiskScore(state.getAccumulatedRiskScore());
        response.setLongTermMemoryWeight(scoringService.calculateLongTermMemoryWeight(state));
        attachDeepfakeMetadataFromPayload(response, payload);
        attachVideoTimelineFromPayload(response, payload);
        attachSemanticDriftFromPayload(response, payload);
        attachMultimodalPipelineTags(response, payload, request);

        String trimmedUserId = userId == null ? "" : userId.trim();
        if (!trimmedUserId.isEmpty() && !"ANONYMOUS".equalsIgnoreCase(trimmedUserId)) {
            try {
                LongTermMemory mem = scoringService.calculateLongTermMemory(trimmedUserId, request, response);
                if (mem != null) {
                    String evType = mem.getEventType() != null ? mem.getEventType() : "RISK_EVENT";
                    contextService.addLongTermMemory(trimmedUserId, deviceId, evType, mem.getSummary(), mem.getDetailText(), mem.getImpactScore());
                    if (state.getLongTermMemories() == null) {
                        state.setLongTermMemories(new ArrayList<>());
                    }
                    mem.setMemoryTier(mem.getImpactScore() >= antifraudConfig.getMemory().getCriticalImpactThreshold() ? "CRITICAL" : "RECENT");
                    state.getLongTermMemories().add(0, mem);
                }
            } catch (Exception e) {
                log.warn("长期记忆写入失败（不影响主流程）: {}", e.getMessage());
            }
            CompletableFuture.runAsync(() -> {
                try {
                    scoringService.updateUserProfile(trimmedUserId, response);
                } catch (Exception e) {
                    log.warn("用户画像异步更新失败: {}", e.getMessage());
                }
            }, ragTaskExecutor);
        }

        boolean riskNeedsUiAttention = isHighRisk || isMediumRisk;
        response.setTriggerGuardianAlert(riskNeedsUiAttention);
        response.setGuardianNotified(false);
        if (riskNeedsUiAttention && !trimmedUserId.isEmpty() && !"ANONYMOUS".equalsIgnoreCase(trimmedUserId)) {
            try {
                String sug = response.getSuggestion() != null ? response.getSuggestion() : "";
                boolean notified = guardianService.triggerAlert(trimmedUserId, response.getRiskLevel(), sug);
                response.setGuardianNotified(notified);
            } catch (Exception e) {
                log.warn("监护人预警调用失败: {}", e.getMessage());
            }
        }

        attachInterventionPlan(response, appliedStrategyUserType, isHighRisk, isMediumRisk);
        appendDispositionStrategyFooter(response);

        if ((response.getEvidence() == null || response.getEvidence().isBlank()) && modelEvidence != null && !modelEvidence.isBlank()) {
            response.setEvidence(modelEvidence);
        }

        // RAG 更新改为由前端显式调用独立接口触发（避免“每次分析都尝试写入/学习”）。

        String inputText = (String) payload.get("finalInputText");
        String imageBase64 = firstPayloadString(payload, "raw_image_base64", "rawImageBase64", "image_base64");
        String audioBase64 = firstPayloadString(payload, "raw_audio_base64", "rawAudioBase64", "audio_base64");
        String audioMimeType = request.getAudioData() != null ? request.getAudioData().getContentType() : null;
        contextService.updateConversationHistory(state, request, inputText, response, dynamicScore, imageBase64, audioBase64, audioMimeType, sessionId);

        CompletableFuture.runAsync(() -> {
            try {
                saveToDatabase(request, response, dynamicScore, sessionId, inputText, userId, deviceId, payload);
            } catch (Exception e) {
                log.error("【异步任务】持久化任务发生未捕获异常", e);
            }
        }, ragTaskExecutor);

        response.setLongTermMemories(buildLongTermMemoryPreview(state));
        response.setSessionId(sessionId);
        return response;
    }

    private static boolean isCnnPrescreenSafeResponse(FraudResponse response) {
        if (response == null) {
            return false;
        }
        if (response.isFraud()) {
            return false;
        }
        String sug = response.getSuggestion() == null ? "" : response.getSuggestion().trim();
        String ev = response.getEvidence() == null ? "" : response.getEvidence().trim();
        // 与 buildCnnPrescreenSafeResponse 的文案/证据对齐（避免误判正常大模型结果）
        return sug.startsWith("【初筛·本地 TextCNN】判定为正常文本")
                && ev.startsWith("cnn_fraud_score=");
    }

    private static boolean isModelParseError(FraudResponse response) {
        return response != null
                && response.getRiskLevel() != null
                && "PARSE_ERROR".equalsIgnoreCase(response.getRiskLevel().trim());
    }

    private static List<LongTermMemoryItemResponse> buildLongTermMemoryPreview(SessionState state) {
        if (state == null || state.getLongTermMemories() == null || state.getLongTermMemories().isEmpty()) {
            return List.of();
        }
        final int cap = 25;
        List<LongTermMemoryItemResponse> out = new ArrayList<>();
        int n = 0;
        for (LongTermMemory m : state.getLongTermMemories()) {
            if (m == null) {
                continue;
            }
            if (n++ >= cap) {
                break;
            }
            String sum = m.getSummary();
            if (sum != null && sum.length() > 400) {
                sum = sum.substring(0, 400) + "…";
            }
            out.add(LongTermMemoryItemResponse.builder()
                    .id(m.getId())
                    .eventType(m.getEventType())
                    .summary(sum)
                    .impactScore(m.getImpactScore())
                    .eventTimestamp(m.getEventTimestamp())
                    .deviceId(m.getDeviceId())
                    .build());
        }
        return out;
    }

    private StrategyPick resolveRiskStrategy(FraudRequest request) {
        String roleKey = RiskStrategyUserTypeResolver.resolve(request != null ? request.getUserRole() : null);
        return strategyConfigRepository.findByUserType(roleKey)
                .map(e -> new StrategyPick(e, roleKey))
                .orElseGet(() -> fallbackDefaultStrategyPick(roleKey));
    }

    private StrategyPick fallbackDefaultStrategyPick(String roleKey) {
        if (!"DEFAULT".equals(roleKey)) {
            log.info("未在库中命中角色策略 [{}]，回退 DEFAULT 阈值", roleKey);
        }
        RiskStrategyEntity def = strategyConfigRepository.findByUserType("DEFAULT").orElseGet(() -> {
            RiskStrategyEntity d = new RiskStrategyEntity();
            d.setUserType("DEFAULT");
            d.setBlockThreshold(62);
            d.setAlertThreshold(38);
            d.setBlockAlertMessage("高风险行为已阻断");
            d.setSoftAlertMessage("检测到可疑行为");
            return d;
        });
        return new StrategyPick(def, "DEFAULT");
    }

    /**
     * 标注本次实际走到的多模态与深度模型环节，便于答辩/前端展示与赛题③对齐。
     */
    private void attachMultimodalPipelineTags(FraudResponse response, Map<String, Object> payload, FraudRequest request) {
        if (response == null) {
            return;
        }
        LinkedHashSet<String> tags = new LinkedHashSet<>();
        if (request != null) {
            if (request.getText() != null && !request.getText().isBlank()) {
                tags.add("TEXT");
            }
            if ((request.getAudioBase64() != null && !request.getAudioBase64().isBlank())
                    || (request.getAudioData() != null && !request.getAudioData().isEmpty())) {
                tags.add("ASR_SPEECH_TO_TEXT");
                tags.add("AUDIO_ASR");
            }
            if ((request.getImageBase64() != null && !request.getImageBase64().isBlank())
                    || (request.getImageData() != null && !request.getImageData().isEmpty())) {
                tags.add("OCR_IMAGE_TEXT");
                tags.add("IMAGE");
            }
            if ((request.getVideoBase64() != null && !request.getVideoBase64().isBlank())
                    || (request.getVideoData() != null && !request.getVideoData().isEmpty())) {
                tags.add("VIDEO_CLIP");
                tags.add("ASR_SPEECH_TO_TEXT");
            }
            if ((request.getFaceImage() != null && !request.getFaceImage().isEmpty())
                    || (request.getFaceFrames() != null && request.getFaceFrames().stream().anyMatch(f -> f != null && !f.isEmpty()))
                    || (request.getFaceImageBase64List() != null
                    && request.getFaceImageBase64List().stream().anyMatch(s -> s != null && !s.isBlank()))) {
                tags.add("FACE_OR_MULTIFRAME");
            }
            if (request.getPackageName() != null && !request.getPackageName().isBlank()) {
                tags.add("APP_SOURCE_CONTEXT");
            }
        }
        if (payload != null) {
            if (firstPayloadString(payload, "raw_image_base64", "rawImageBase64", "image_base64") != null) {
                tags.add("IMAGE_PIXEL_CHANNEL");
            }
            if (firstPayloadString(payload, "raw_audio_base64", "rawAudioBase64", "audio_base64") != null) {
                tags.add("AUDIO_BYTES_CHANNEL");
            }
            if (firstPayloadString(payload, "face_image_base64", "faceImageBase64") != null) {
                tags.add("FACE_IMAGE_CHANNEL");
            }
            if (firstPayloadValue(payload, "video_timeline_events", "videoTimelineEvents", "timeline_events") != null) {
                tags.add("VIDEO_TIMELINE");
            }
            if (firstPayloadString(payload, "av_sync_status", "avSyncStatus") != null) {
                tags.add("AV_SYNC_MODEL");
            }
            Object df = payload.get("deepfakeResult");
            if (df instanceof Boolean || firstPayloadDouble(payload, "deepfakeConfidence", "deepfake_confidence") != null) {
                tags.add("DEEPFAKE_DL");
            }
        }
        IntegrationsConfig.Cnn cnn = integrationsConfig.getCnn();
        if (cnn != null && cnn.isEnabled()) {
            tags.add("TEXTCNN_DL_PSCREEN");
        }
        String llmRaw = response.getAtfPredictResponseJson();
        if (llmRaw != null && !llmRaw.isBlank()) {
            tags.add("LLM_FINAL_JUDGMENT");
        }
        tags.add("LLM_MULTIMODAL_FUSION");
        response.setMultimodalPipelineTags(new ArrayList<>(tags));
    }

    /**
     * 与赛题「分级预警」对齐：由客户端根据 intervention_level / intervention_actions 映射弹窗、语音策略与监护人 UI。
     */
    private void attachInterventionPlan(
            FraudResponse response,
            String appliedStrategyUserType,
            boolean isHighRisk,
            boolean isMediumRisk) {
        if (response == null) {
            return;
        }
        response.setAppliedRiskStrategyUserType(appliedStrategyUserType);
        List<String> guardianLines = new ArrayList<>();
        if (response.isTriggerGuardianAlert()) {
            if (response.isGuardianNotified()) {
                guardianLines.add("监护人联动：已成功向绑定监护人推送风险通报（支持赛题「一键通报」）。");
            } else {
                guardianLines.add("监护人联动：已尝试发起通报，远端未确认成功，请引导用户人工联系监护人复核。");
            }
        }
        if (isHighRisk) {
            response.setInterventionLevel("T3_BLOCK");
            List<String> actions = new ArrayList<>();
            actions.add("分级干预·T3（阻断）：全屏强提示，并中止当前业务流程中的高风险操作线。");
            actions.add("语音侧：建议客户端暂停外放通话/外放语音，并可选播放本地防诈提示音（由 App 实现具体播放策略）。");
            actions.addAll(guardianLines);
            actions.add("个性化阈值：本次使用 risk_strategy 角色键=" + appliedStrategyUserType
                    + "（老人/学生/财会等可在库中单独配置告警/阻断线）。");
            response.setInterventionActions(actions);
            return;
        }
        if (isMediumRisk) {
            response.setInterventionLevel("T2_ALERT");
            List<String> actions = new ArrayList<>();
            actions.add("分级干预·T2（告警）：显著弹窗与非阻塞强提醒，提示用户核实对方身份与转账请求。");
            actions.add("语音侧：建议对用户通话叠加风险提示或改为听筒模式以降低继续受骗概率。");
            actions.addAll(guardianLines);
            actions.add("报告：可调用 GET /api/auth/security-report 生成近期轨迹与防御建议摘要。");
            response.setInterventionActions(actions);
            return;
        }
        response.setInterventionLevel("T0_SAFE");
        response.setInterventionActions(List.of(
                "分级干预·T0（安全）：本次综合风险未达系统告警线，可不强制打断当前操作。",
                "说明：正文中的「诈骗类型」多为话术场景归类；需要材料时可导出《安全监测报告》接口数据。"));
    }

    /**
     * 在 {@link FraudResponse#getSuggestion()}、{@link FraudResponse#getAnalysisDetail()} 末尾追加与分级干预一致的处置策略（阻断/警告/放行及监护人短信等）。
     */
    private static void appendDispositionStrategyFooter(FraudResponse response) {
        if (response == null) {
            return;
        }
        String rl = response.getRiskLevel();
        if (rl != null) {
            String u = rl.trim().toUpperCase(Locale.ROOT);
            if ("SYSTEM_ERROR".equals(u) || "PARSE_ERROR".equals(u)) {
                return;
            }
        }
        String level = response.getInterventionLevel();
        String next = response.getNextAction() == null ? "" : response.getNextAction().trim().toUpperCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        b.append("\n\n【处置策略】");
        boolean block = "T3_BLOCK".equalsIgnoreCase(level) || "BLOCK".equals(next);
        boolean alert = "T2_ALERT".equalsIgnoreCase(level) || "ALERT".equals(next) || "HIGH".equalsIgnoreCase(rl);
        if (block) {
            b.append("阻断：中止当前高风险链路；全屏强提示。");
            b.append(" 语音：停外放/本地防诈音。");
        } else if (alert) {
            b.append("警告：强弹窗提醒，不阻断主流程；可向用户下发短信或站内信弱提示（由 App 配置）。");
            b.append(" 语音：听筒或风险提示。");
        } else {
            b.append("放行：未达告警线，无需阻断与短信强推；可仅界面轻提示。");
        }
        if (response.isTriggerGuardianAlert()) {
            b.append(" 监护人：");
            if (response.isGuardianNotified()) {
                b.append("已向绑定监护人发送短信/推送预警。");
            } else {
                b.append("已尝试短信或推送通报（以客户端与网关配置为准），请引导用户人工复核。");
            }
        } else if (alert || block) {
            b.append(" 监护人：本次未触发强制通报（未登录或未绑定）。");
        }
        String foot = b.toString();
        response.setSuggestion(appendWithoutDuplicateFooter(response.getSuggestion(), foot));
        response.setAnalysisDetail(appendWithoutDuplicateFooter(response.getAnalysisDetail(), foot));
    }

    private static String appendWithoutDuplicateFooter(String base, String footer) {
        if (footer == null || footer.isBlank()) {
            return base;
        }
        if (base != null && base.contains("【处置策略】")) {
            return base;
        }
        if (base == null || base.isBlank()) {
            return footer.trim();
        }
        return base + footer;
    }

    // --- 辅助方法 (保持不变) ---
    /**
     * 与 {@link org.myitcode.antifraud_web.dto.model.ModelInputContext} 序列化字段对齐：
     * 文本、图片 Base64、音频 Base64、深伪结果任一存在即视为有内容（不再误用不存在的 imageData 键）。
     */
    /**
     * 策略表阈值：大于 1 视为百分制（80→0.8），否则视为已是 0–1。
     */
    private static double normalizeStrategyThreshold0To1(Integer threshold) {
        if (threshold == null) {
            return 1.0;
        }
        double t = threshold.doubleValue();
        if (t > 1.0) {
            return Math.min(1.0, t / 100.0);
        }
        return Math.min(1.0, Math.max(0.0, t));
    }

    private static boolean missingEffectiveMultimodalPayload(Map<String, Object> payload) {
        if (payload == null) {
            return true;
        }
        if (nonBlankStringish(payload.get("finalInputText"))) {
            return false;
        }
        if (firstPayloadString(payload, "raw_image_base64", "rawImageBase64", "image_base64") != null) {
            return false;
        }
        if (firstPayloadString(payload, "raw_audio_base64", "rawAudioBase64", "audio_base64") != null) {
            return false;
        }
        // 仅人像 / 深伪通道：Map 里是 face_image_base64，不能依赖 deepfakeResult（可能未序列化或为 null）
        if (firstPayloadString(payload, "face_image_base64", "faceImageBase64") != null) {
            return false;
        }
        return true;
    }

    private static boolean nonBlankStringish(Object v) {
        if (v == null) {
            return false;
        }
        String s = String.valueOf(v);
        return !s.isBlank();
    }

    /** 与 {@link org.myitcode.antifraud_web.dto.model.ModelInputContext} 序列化键（含 snake_case）对齐 */
    private static String firstPayloadString(Map<String, Object> payload, String... keys) {
        if (payload == null) {
            return null;
        }
        for (String k : keys) {
            Object v = payload.get(k);
            if (nonBlankStringish(v)) {
                return String.valueOf(v).trim();
            }
        }
        return null;
    }

    private static Double firstPayloadDouble(Map<String, Object> payload, String... keys) {
        if (payload == null) {
            return null;
        }
        for (String k : keys) {
            Object v = payload.get(k);
            if (v instanceof Number n) {
                return n.doubleValue();
            }
            if (v instanceof String s && !s.isBlank()) {
                try {
                    return Double.parseDouble(s.trim());
                } catch (NumberFormatException ignored) {
                    // next key
                }
            }
        }
        return null;
    }

    private static Integer firstPayloadInt(Map<String, Object> payload, String... keys) {
        if (payload == null) {
            return null;
        }
        for (String k : keys) {
            Object v = payload.get(k);
            if (v instanceof Number n) {
                return n.intValue();
            }
            if (v instanceof String s && !s.isBlank()) {
                try {
                    return Integer.parseInt(s.trim());
                } catch (NumberFormatException ignored) {
                    // next key
                }
            }
        }
        return null;
    }

    /**
     * 人像/深伪通道且无音频、无视频、无较长用户配文时，只做 DF，不调通用大模型研判接口。
     * 排除「弱 OCR 自动补 DF」的普通图（仅有 face_image_base64 但语义非肖像），仍走大模型。
     */
    private static boolean shouldSkipLlmForDfOnly(FraudRequest request, Map<String, Object> payload) {
        if (!isPortraitOrFacePrimedPipeline(payload)) {
            return false;
        }
        if (!explicitPortraitDeepfakeIntent(request, payload)) {
            return false;
        }
        if (requestHasAudioOrVideo(request)) {
            return false;
        }
        if (firstPayloadString(payload, "raw_audio_base64", "rawAudioBase64", "audio_base64") != null) {
            return false;
        }
        return !hasSubstantiveUserText(request);
    }

    /** FACE_* 显式人像请求，或单图 {@code IMAGE} 且语义初判为肖像类。 */
    private static boolean explicitPortraitDeepfakeIntent(FraudRequest request, Map<String, Object> payload) {
        if (request != null && request.getInputType() != null) {
            String u = request.getInputType().trim().toUpperCase(Locale.ROOT);
            if ("FACE_IMAGE".equals(u) || "FACE".equals(u) || "PORTRAIT".equals(u) || "FACE_PORTRAIT".equals(u)
                    || "FACE_DEEPFAKE".equals(u) || "DEEPFAKE_PORTRAIT".equals(u) || "DEEPFAKE_FACE".equals(u)) {
                return true;
            }
        }
        Object kind = payload == null ? null : payload.get("imageSemanticKind");
        if (kind == null && payload != null) {
            kind = payload.get("image_semantic_kind");
        }
        return kind != null && "PORTRAIT_LIKE".equalsIgnoreCase(String.valueOf(kind).trim());
    }

    private static boolean requestHasAudioOrVideo(FraudRequest request) {
        if (request == null) {
            return false;
        }
        if (request.getAudioData() != null && !request.getAudioData().isEmpty()) {
            return true;
        }
        if (request.getAudioBase64() != null && !request.getAudioBase64().isBlank()) {
            return true;
        }
        if (request.getVideoData() != null && !request.getVideoData().isEmpty()) {
            return true;
        }
        return request.getVideoBase64() != null && !request.getVideoBase64().isBlank();
    }

    private static boolean hasSubstantiveUserText(FraudRequest request) {
        if (request == null || request.getText() == null) {
            return false;
        }
        return request.getText().trim().length() >= 12;
    }

    private static void appendDeepfakeScoreLineToPayloadIfPresent(Map<String, Object> payload) {
        if (payload == null) {
            return;
        }
        Double r = firstPayloadDouble(payload, "deepfakeRealism", "deepfake_realism");
        Double d = firstPayloadDouble(payload, "deepfakeSyntheticProb", "deepfake_synthetic_prob");
        Double conf = firstPayloadDouble(payload, "deepfakeConfidence", "deepfake_confidence");
        if (r == null && d == null && conf == null) {
            return;
        }
        StringBuilder line = new StringBuilder("\n\n【深伪接口分值】");
        if (r != null) {
            line.append(String.format(Locale.ROOT, " Realism=%.4f", r));
        }
        if (d != null) {
            line.append(String.format(Locale.ROOT, " Deepfake=%.4f", d));
        } else if (conf != null) {
            line.append(String.format(Locale.ROOT, " 伪造置信度=%.4f", conf));
        }
        Object dr = payload.get("deepfakeResult");
        if (dr instanceof Boolean b) {
            line.append("；接口判定伪造=").append(b);
        }
        String base = payload.get("finalInputText") instanceof String s ? s : "";
        payload.put("finalInputText", base + line);
    }

    private static FraudResponse buildDeepfakeOnlyFraudResponse(Map<String, Object> payload) {
        boolean fake = false;
        Object dr0 = payload.get("deepfakeResult");
        if (dr0 instanceof Boolean b) {
            fake = b;
        }
        Double synth = firstPayloadDouble(payload, "deepfakeSyntheticProb", "deepfake_synthetic_prob");
        Double realism = firstPayloadDouble(payload, "deepfakeRealism", "deepfake_realism");
        Double conf = firstPayloadDouble(payload, "deepfakeConfidence", "deepfake_confidence");
        double synthetic = synth != null ? synth : (conf != null ? conf : 0.0);
        boolean isFraud = fake || synthetic >= 0.55;

        StringBuilder sb = new StringBuilder();
        sb.append("【深伪检测】本次仅调用人脸深伪接口，未调用通用大模型研判。\n");
        if (realism != null) {
            sb.append(String.format(Locale.ROOT, "Realism（真实度倾向）: %.4f\n", realism));
        }
        if (synth != null) {
            sb.append(String.format(Locale.ROOT, "Deepfake（伪造度倾向）: %.4f\n", synth));
        } else if (conf != null) {
            sb.append(String.format(Locale.ROOT, "伪造置信度: %.4f\n", conf));
        }
        sb.append("如需结合话术或音频综合研判，请补充文字说明或上传音频/视频。");

        StringBuilder ev = new StringBuilder("df_only=true");
        if (realism != null) {
            ev.append(String.format(Locale.ROOT, " realism=%.6f", realism));
        }
        if (synth != null) {
            ev.append(String.format(Locale.ROOT, " deepfake=%.6f", synth));
        }

        return FraudResponse.builder()
                .isFraud(isFraud)
                .riskLevel(isFraud ? "HIGH" : "SAFE")
                .nextAction(isFraud ? "ALERT" : "ALLOW")
                .confidence(Math.min(0.95, Math.max(0.08, synthetic > 0 ? synthetic : 0.08)))
                .suggestion(sb.toString())
                .briefSummary("深伪直出（未调大模型研判）")
                .evidence(ev.toString())
                .build();
    }

    /**
     * 将 ETL 产出的人像/多帧深伪元数据写回 HTTP 响应，便于前端展示聚合结论。
     */
    private static void attachDeepfakeMetadataFromPayload(FraudResponse response, Map<String, Object> payload) {
        if (response == null || payload == null) {
            return;
        }
        Object dr = payload.get("deepfakeResult");
        if (dr instanceof Boolean b) {
            response.setDeepfakeDetected(b);
        }
        Object dc = payload.get("deepfakeConfidence");
        if (dc instanceof Number n) {
            response.setDeepfakeConfidenceValue(n.doubleValue());
        } else if (dc instanceof String s && !s.isBlank()) {
            try {
                response.setDeepfakeConfidenceValue(Double.parseDouble(s.trim()));
            } catch (NumberFormatException ignored) {
                // ignore
            }
        }
        Object fc = payload.get("deepfakeFrameCount");
        if (fc instanceof Number n) {
            response.setDeepfakeFrameCount(n.intValue());
        }
        Object ff = payload.get("deepfakeFlaggedFrames");
        if (ff instanceof Number n) {
            response.setDeepfakeFlaggedFrameCount(n.intValue());
        }
        Object note = payload.get("deepfakeAggregateNote");
        if (note instanceof String s && !s.isBlank()) {
            response.setDeepfakeAggregateNote(s.trim());
        }
        Object drm = payload.get("deepfakeRealism");
        if (drm == null) {
            drm = payload.get("deepfake_realism");
        }
        if (drm instanceof Number n) {
            response.setDeepfakeRealism(n.doubleValue());
        }
        Object dsp = payload.get("deepfakeSyntheticProb");
        if (dsp == null) {
            dsp = payload.get("deepfake_synthetic_prob");
        }
        if (dsp instanceof Number n) {
            response.setDeepfakeSyntheticProb(n.doubleValue());
        }
    }

    private void attachVideoTimelineFromPayload(FraudResponse response, Map<String, Object> payload) {
        if (response == null || payload == null) {
            return;
        }
        response.setVideoDurationSec(firstPayloadDouble(payload, "video_duration_sec", "videoDurationSec"));
        response.setVideoFps(firstPayloadDouble(payload, "video_fps", "videoFps"));
        response.setVideoFrameCount(firstPayloadInt(payload, "video_frame_count", "videoFrameCount"));
        response.setVideoSampledFrameCount(firstPayloadInt(payload, "video_sampled_frame_count", "videoSampledFrameCount"));
        String summary = firstPayloadString(payload, "video_evidence_summary", "videoEvidenceSummary");
        if (summary != null) {
            response.setVideoEvidenceSummary(summary);
        }
        String avStatus = firstPayloadString(payload, "av_sync_status", "avSyncStatus");
        if (avStatus != null) {
            response.setAvSyncStatus(avStatus);
        }
        response.setAvSyncScore(firstPayloadDouble(payload, "av_sync_score", "avSyncScore"));
        response.setAvSyncMaxOffsetMs(firstPayloadDouble(payload, "av_sync_max_offset_ms", "avSyncMaxOffsetMs"));
        String avReason = firstPayloadString(payload, "av_sync_reason", "avSyncReason");
        if (avReason != null) {
            response.setAvSyncReason(avReason);
        }
        Object rawSegments = firstPayloadValue(payload, "av_sync_suspect_segments", "avSyncSuspectSegments");
        if (rawSegments != null) {
            try {
                List<AvSyncSegment> segments = objectMapper.convertValue(
                        rawSegments, new TypeReference<List<AvSyncSegment>>() {});
                response.setAvSyncSuspectSegments(segments);
            } catch (IllegalArgumentException e) {
                log.warn("音画同步片段回填失败: {}", e.getMessage());
            }
        }

        Object rawEvents = firstPayloadValue(payload,
                "video_timeline_events", "videoTimelineEvents", "timeline_events", "timelineEvents");
        if (rawEvents == null) {
            return;
        }
        try {
            List<VideoTimelineEvent> events = objectMapper.convertValue(
                    rawEvents, new TypeReference<List<VideoTimelineEvent>>() {});
            if (events != null && !events.isEmpty()) {
                response.setTimelineEvents(events);
            }
        } catch (IllegalArgumentException e) {
            log.warn("视频时间轴事件回填失败: {}", e.getMessage());
        }
    }

    private static void attachSemanticDriftFromPayload(FraudResponse response, Map<String, Object> payload) {
        if (response == null || payload == null) {
            return;
        }
        Object drift = firstPayloadValue(payload, "semantic_drift_score", "semanticDriftScore");
        if (drift instanceof Number n) {
            response.setSemanticDriftScore(n.doubleValue());
        }
        Object sim = firstPayloadValue(payload, "semantic_drift_similarity", "semanticDriftSimilarity");
        if (sim instanceof Number n) {
            response.setSemanticDriftSimilarity(n.doubleValue());
        }
        Object warn = firstPayloadValue(payload, "semantic_drift_warning", "semanticDriftWarning");
        if (warn instanceof String s && !s.isBlank()) {
            response.setSemanticDriftWarning(s.trim());
            String ev = response.getEvidence();
            String addon = "语义偏离预警：" + s.trim();
            response.setEvidence(ev == null || ev.isBlank() ? addon : ev + " | " + addon);
        }
        Object ref = firstPayloadValue(payload, "semantic_drift_baseline_ref", "semanticDriftBaselineRef");
        if (ref instanceof String s && !s.isBlank()) {
            response.setSemanticDriftBaselineRef(s.trim());
        }
    }

    private static Object firstPayloadValue(Map<String, Object> payload, String... keys) {
        for (String k : keys) {
            if (payload.containsKey(k)) {
                return payload.get(k);
            }
        }
        return null;
    }

    private String getValidSessionId(FraudRequest request) {
        if (request.getSessionId() != null && !request.getSessionId().trim().isEmpty()) {
            return request.getSessionId();
        }
        // 注意：不要在服务层用 deviceId 兜底生成固定 sessionId。
        // Web 端若带了 deviceId 但未显式传 sessionId，会导致 Redis 复用旧会话、累计分与历史上下文串台，
        // 出现「前端显示的输入」与「本次大模型研判」不对应的错觉。
        // 移动端会话由 Controller 统一注入（见 FraudController#analyzeFromMobile）。
        return UUID.randomUUID().toString();
    }

    private FraudResponse createSafeFallbackResponse(String errorMsg) {
        return FraudResponse.builder()
                .isFraud(false)
                .riskLevel("UNKNOWN")
                .suggestion(errorMsg + "，本次未给出安全放行结论，请人工复核或稍后重试。")
                .briefSummary("系统异常，需人工复核")
                .nextAction("MANUAL_REVIEW")
                .dynamicRiskScore(0.0)
                .build();
    }

    private FraudResponse parseModelResult(String resultJson) {
        try {
            FraudResponse parsed = objectMapper.readValue(resultJson, FraudResponse.class);
            parsed.setAtfPredictResponseJson(resultJson);
            JsonNode atfRoot = objectMapper.readTree(resultJson);
            JsonNode rag = atfRoot.get("rag_reference");
            if (rag != null && rag.isArray() && !rag.isEmpty()) {
                List<Map<String, Object>> refs = new ArrayList<>();
                for (JsonNode n : rag) {
                    if (n != null && n.isObject()) {
                        refs.add(objectMapper.convertValue(n, new TypeReference<Map<String, Object>>() {}));
                    }
                }
                parsed.setAtfRagReference(refs);
            }
            // 兼容：大模型接口只返回少量字段时，尽量补齐 confidence/isFraud，避免总是算出 0 分
            if (parsed.getConfidence() == 0.0) {
                JsonNode node = atfRoot;
                // 常见字段：risk_score / score / prob / probability
                Double score = firstDouble(node, "risk_score", "score", "prob", "probability", "confidence");
                if (score != null) {
                    parsed.setConfidence(score);
                } else {
                    // 常见字段：label/risk_level（注意：回包 result 多为自然语言研判正文，不应当当作离散 label）
                    String label = firstText(node, "label", "risk_level", "riskLevel");
                    if (label != null) {
                        String l = label.trim().toLowerCase(Locale.ROOT);
                        if (l.contains("fraud") || l.contains("scam") || l.contains("risk") || l.contains("high")) {
                            parsed.setConfidence(0.9);
                            parsed.setFraud(true);
                        } else if (l.contains("safe") || l.contains("normal") || l.contains("low")) {
                            parsed.setConfidence(0.1);
                            parsed.setFraud(false);
                        }
                    }
                }
            }
            return fillFromGenericJson(parsed, resultJson);
        } catch (Exception e) {
            log.error("解析通用大模型研判返回失败: {}", SensitiveDataMasker.preview(resultJson, 500), e);
            return FraudResponse.builder()
                    .atfPredictResponseJson(resultJson)
                    .riskLevel("PARSE_ERROR")
                    .suggestion("大模型返回解析失败")
                    .briefSummary("大模型返回解析失败")
                    .build();
        }
    }

    /**
     * 填充结构化展示：{@code brief_summary} 中同时保留大模型正文「风险评分：…」摘录（若有）与系统 {@code dynamic_risk_score} 对应的综合分。
     */
    private static void populateStructuredModelFields(
            FraudResponse response,
            String modelCore,
            String analysisDetailBody,
            double dynamicRiskScore) {
        if (response == null) {
            return;
        }
        String core = modelCore == null ? "" : modelCore.trim();
        if (looksLikeSubtitleShrapnel(core) && analysisDetailBody != null) {
            int idx = analysisDetailBody.indexOf("【分析结论】");
            if (idx >= 0) {
                String tail = analysisDetailBody.substring(idx + "【分析结论】".length()).trim();
                if (!tail.isBlank() && tail.length() >= Math.max(24, core.length())) {
                    core = tail;
                }
            }
        }
        String scan = core;
        if ((scan == null || scan.isBlank()) && analysisDetailBody != null) {
            scan = analysisDetailBody.trim();
        }
        String fraudType = inferFraudTypeFromModelText(scan);
        if (fraudType != null && !fraudType.isBlank()) {
            response.setFraudTypeLabel(fraudType);
        } else if (!core.isBlank()) {
            String legacy = extractFraudTypeLabel(core);
            if (legacy != null && !legacy.isBlank()) {
                response.setFraudTypeLabel(legacy);
            }
        }
        String modelRiskLiteral = extractLiteralModelRiskScore(core, analysisDetailBody);
        String composite = String.format(Locale.ROOT, "%.2f", Math.min(1.0, Math.max(0.0, dynamicRiskScore))) + "分";
        String scoreSeg;
        if (modelRiskLiteral != null && !modelRiskLiteral.isBlank()) {
            scoreSeg = "风险评分：" + modelRiskLiteral + "；综合分：" + composite;
        } else {
            scoreSeg = "综合分：" + composite;
        }
        if (fraudType != null && !fraudType.isBlank()) {
            response.setBriefSummary("诈骗类型：" + fraudType + "；" + scoreSeg);
        } else {
            response.setBriefSummary(scoreSeg);
        }
        if (analysisDetailBody != null && !analysisDetailBody.isBlank()) {
            response.setAnalysisDetail(analysisDetailBody.trim());
        }
    }

    /**
     * 从模型正文或「相似话术」拼装稿中解析诈骗类型标签（兼容「诈骗类型：…」与〔1〕类型·相似度 两种写法）。
     */
    private static String inferFraudTypeFromModelText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String fromStandard = extractFraudTypeLabel(text);
        if (fromStandard != null && !fromStandard.isBlank()) {
            return fromStandard.trim();
        }
        Matcher m1 = Pattern.compile("〔\\d+〕\\s*([^·：\\n]+?)\\s*·\\s*\\d").matcher(text);
        if (m1.find()) {
            return m1.group(1).trim();
        }
        Matcher m2 = Pattern.compile("〔\\d+〕\\s*([^：\\n]+?)\\s*：").matcher(text);
        if (m2.find()) {
            return m2.group(1).trim();
        }
        Matcher m3 = Pattern.compile("风险类型[：:]\\s*([^\\n；;]+)").matcher(text);
        if (m3.find()) {
            return m3.group(1).trim();
        }
        return null;
    }

    /**
     * 从大模型正文中截取「风险评分：」后的原文（保留模型口径，如 {@code 7/10}、{@code 8分} 等）；无该行则返回 null。
     */
    private static String extractLiteralModelRiskScore(String... chunks) {
        StringBuilder pack = new StringBuilder();
        for (String c : chunks) {
            if (c == null || c.isBlank()) {
                continue;
            }
            if (pack.length() > 0) {
                pack.append('\n');
            }
            pack.append(c.trim());
        }
        if (pack.isEmpty()) {
            return null;
        }
        Matcher m = RISK_SCORE_PATTERN.matcher(pack.toString());
        if (!m.find()) {
            return null;
        }
        String tail = m.group(1).trim();
        if (tail.isEmpty()) {
            return null;
        }
        return tail.length() > 56 ? tail.substring(0, 55) + "…" : tail;
    }

    private static final int MAX_PREFIX_TRANSCRIPT_CHARS = 50_000;

    private static void attachInputAndModelSlices(FraudResponse response, Map<String, Object> etlPayload,
                                                  String finalInputText, String modelSuggestion) {
        if (response == null) {
            return;
        }
        if (modelSuggestion != null && !modelSuggestion.isBlank()) {
            response.setAtfReply(modelSuggestion.trim());
        }
        String preferred = firstPayloadString(etlPayload, "asr_subtitle_for_storage", "asrSubtitleForStorage");
        if (preferred != null && !preferred.isBlank()) {
            String formatted = formatSrtLikeSubtitleToChronologicalDialogue(preferred);
            if (formatted != null && !formatted.isBlank()) {
                preferred = formatted;
            }
        }
        String t0 = (preferred != null && !preferred.isBlank()) ? preferred : finalInputText;
        if (t0 == null || t0.isBlank()) {
            return;
        }
        String t = t0.trim();
        if (isEtlErrorOrEmptyPlaceholder(t)) {
            return;
        }
        if (t.length() > MAX_PREFIX_TRANSCRIPT_CHARS) {
            t = t.substring(0, MAX_PREFIX_TRANSCRIPT_CHARS)
                    + "\n…（输入过长，已截断前 " + MAX_PREFIX_TRANSCRIPT_CHARS + " 字）";
        }
        response.setInputTranscript(t);
    }

    // 兼容常见 SRT：可选序号 + 时间轴 + 若干行文本（带 [spk_0]/[spk_1] 标签）
    // 说明：部分 ASR 会输出 "->" / "—>" / "→" 等箭头；毫秒分隔符也可能为 "," 或 "."
    private static final Pattern SRT_TIME_LINE = Pattern.compile(
            "^\\s*\\d{2}:\\d{2}:\\d{2}[,\\.]\\d{1,3}\\s*(?:--?>|—>|→)\\s*\\d{2}:\\d{2}:\\d{2}[,\\.]\\d{1,3}\\s*$"
    );
    private static final Pattern SRT_INDEX_LINE = Pattern.compile("^\\s*\\d+\\s*$");
    private static final Pattern SRT_SPK_TAG = Pattern.compile("^\\s*\\[(spk[_-]?(\\d+))\\]\\s*(.*)\\s*$", Pattern.CASE_INSENSITIVE);

    /**
     * 将 ASR 的字幕表/SRT 串转为「按时间顺序、你一句我一句」的对话文本，供前端展示。
     * 若解析失败则返回原串（保持可用性）。
     */
    private static String formatSrtLikeSubtitleToChronologicalDialogue(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (s.isBlank()) {
            return s;
        }
        // 快速判定：至少包含一行时间轴
        if (!(s.contains("-->") || s.contains("->") || s.contains("—>") || s.contains("→"))) {
            return s;
        }
        String[] lines = s.split("\n");
        StringBuilder out = new StringBuilder();
        int i = 0;
        boolean any = false;
        while (i < lines.length) {
            String line = lines[i] == null ? "" : lines[i].trim();
            if (line.isEmpty()) {
                i++;
                continue;
            }
            if (SRT_INDEX_LINE.matcher(line).matches()) {
                i++;
                if (i >= lines.length) break;
                line = lines[i] == null ? "" : lines[i].trim();
            }
            if (!SRT_TIME_LINE.matcher(line).matches()) {
                i++;
                continue;
            }
            // consume time line
            i++;
            List<String> textLines = new ArrayList<>();
            while (i < lines.length) {
                String tl = lines[i] == null ? "" : lines[i].trim();
                if (tl.isEmpty()) {
                    break;
                }
                // 若遇到下一条的序号或时间轴，停止（兼容无空行分隔的导出）
                if (SRT_INDEX_LINE.matcher(tl).matches() || SRT_TIME_LINE.matcher(tl).matches()) {
                    break;
                }
                textLines.add(tl);
                i++;
            }
            // skip blank separator if present
            while (i < lines.length && (lines[i] == null || lines[i].trim().isEmpty())) {
                i++;
            }
            if (textLines.isEmpty()) {
                continue;
            }
            String merged = String.join(" ", textLines).trim();
            if (merged.isEmpty()) {
                continue;
            }
            String speaker = null;
            String content = merged;
            Matcher m = SRT_SPK_TAG.matcher(merged);
            if (m.matches()) {
                String n = m.group(2);
                String tail = m.group(3);
                content = (tail == null ? "" : tail.trim());
                if (n != null) {
                    try {
                        int idx = Integer.parseInt(n);
                        speaker = "说话人" + (idx + 1);
                    } catch (NumberFormatException ignored) {
                        // ignore
                    }
                }
            }
            if (content.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            if (speaker != null) {
                out.append(speaker).append("：").append(content);
            } else {
                out.append(content);
            }
            any = true;
        }
        return any ? out.toString() : s;
    }

    /**
     * 与 {@link #MODEL_OUTPUT_REJECTED_TRANSCRIPT_HINT} 一致：仅当无法从 rag_reference 拼出展示稿且 suggestion 仍为 ASR 时间轴形态时的占位说明。
     */
    private static boolean isTranscriptRejectionPlaceholder(String modelSuggestion) {
        if (modelSuggestion == null || modelSuggestion.isBlank()) {
            return false;
        }
        String t = modelSuggestion.trim();
        return t.equals(MODEL_OUTPUT_REJECTED_TRANSCRIPT_HINT)
                || t.startsWith(MODEL_OUTPUT_REJECTED_TRANSCRIPT_HINT);
    }

    /**
     * 用户可读「分析」正文：仅拼接模型侧结论，不再嵌入 ASR/OCR 输入（转写见 {@code input_transcript} 独立字段）。
     */
    private static String composeUserInputWithModelAnalysis(String finalInputText, String modelSuggestion) {
        String model = modelSuggestion == null ? "" : modelSuggestion.trim();
        if (isTranscriptRejectionPlaceholder(modelSuggestion)) {
            return model;
        }
        return model;
    }

    /**
     * 系统判定 SAFE 但模型正文写了具体「诈骗类型」时，易产生「标题安全、正文像有风险」的误解，追加统一口径说明。
     */
    private static void appendSafeModelConsistencyFootnote(FraudResponse response) {
        if (response == null) {
            return;
        }
        if (!"SAFE".equalsIgnoreCase(response.getRiskLevel())) {
            return;
        }
        String label = response.getFraudTypeLabel();
        if (label == null || label.isBlank() || label.contains("无风险")) {
            return;
        }
        String foot = "\n\n【系统说明】上文「诈骗类型」为话术场景标签（来自通用大模型研判正文或辅助解析）。"
                + " 语音转写由 ASR 完成，见 input_transcript。是否高风险请以「风险等级」「综合风险分（dynamic_risk_score）」为准。";
        if (response.getSuggestion() != null && !response.getSuggestion().isBlank()) {
            response.setSuggestion(response.getSuggestion() + foot);
        }
        if (response.getAnalysisDetail() != null && !response.getAnalysisDetail().isBlank()) {
            response.setAnalysisDetail(response.getAnalysisDetail() + foot);
        }
    }

    private static boolean isEtlErrorOrEmptyPlaceholder(String t) {
        if (t == null || t.isBlank()) {
            return true;
        }
        return t.startsWith("[服务异常") || t.startsWith("[无法识别") || t.startsWith("[识别服务");
    }

    private static final Pattern FRAUD_TYPE_PATTERN = Pattern.compile("诈骗类型\\s*[：:]\\s*([^\\n\\r]+)");
    private static final Pattern RISK_SCORE_PATTERN = Pattern.compile("风险评分\\s*[：:]\\s*([^\\n\\r]+)");
    private static final Pattern RISK_SLASH_TEN_PATTERN = Pattern.compile("(\\d{1,2})\\s*[/／]\\s*10");

    /**
     * 若模型正文给出 1–10 分制的「风险评分」，则把综合分抬到与策略阈值一致，避免仅靠偏低的 confidence 判 SAFE。
     */
    private double applyNarrativeTenPointFloor(
            double dynamicScore,
            double alertTh,
            double blockTh,
            String modelSuggestion,
            String composedDisplay) {
        AntifraudConfig.NarrativeRisk nr = antifraudConfig.getScoring().getNarrativeRisk();
        if (nr == null || !nr.isEnabled()) {
            return dynamicScore;
        }
        Integer p = parseNarrativeTenPointRisk(modelSuggestion, composedDisplay);
        if (p == null) {
            return dynamicScore;
        }
        double d = dynamicScore;
        if (p >= nr.getBlockAtPoints()) {
            d = Math.max(d, blockTh);
        } else if (p >= nr.getStrongWarnAtPoints()) {
            d = Math.max(d, (alertTh + blockTh) / 2.0);
        } else if (p >= nr.getWarnAtPoints()) {
            d = Math.max(d, alertTh + 1e-6);
        }
        d = Math.min(d, 1.0);
        if (d > dynamicScore + 1e-9) {
            log.info("【正文风险分对齐】解析到 {} 分(十档)，综合分 {} → {}（alertTh={} blockTh={}）",
                    p,
                    String.format(Locale.ROOT, "%.4f", dynamicScore),
                    String.format(Locale.ROOT, "%.4f", d),
                    String.format(Locale.ROOT, "%.4f", alertTh),
                    String.format(Locale.ROOT, "%.4f", blockTh));
        }
        return d;
    }

    private static Integer parseNarrativeTenPointRisk(String modelSuggestion, String composedDisplay) {
        Integer a = parseNarrativeTenPointFromSingleText(modelSuggestion);
        if (a != null) {
            return a;
        }
        return parseNarrativeTenPointFromSingleText(composedDisplay);
    }

    private static Integer parseNarrativeTenPointFromSingleText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher m = RISK_SCORE_PATTERN.matcher(text);
        if (!m.find()) {
            return null;
        }
        String tail = m.group(1).trim();
        Matcher slash = RISK_SLASH_TEN_PATTERN.matcher(tail);
        if (slash.find()) {
            return clampTenPoint(Integer.parseInt(slash.group(1)));
        }
        Matcher num = Pattern.compile("(\\d{1,2})").matcher(tail);
        if (!num.find()) {
            return null;
        }
        return clampTenPoint(Integer.parseInt(num.group(1)));
    }

    private static Integer clampTenPoint(int v) {
        if (v >= 1 && v <= 10) {
            return v;
        }
        return null;
    }

    private static String extractFraudTypeLabel(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = FRAUD_TYPE_PATTERN.matcher(text);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String extractBriefSummary(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        if (looksLikeSubtitleShrapnel(text)) {
            return null;
        }
        String fraudType = extractFraudTypeLabel(text);
        if (fraudType != null) {
            Matcher sm = RISK_SCORE_PATTERN.matcher(text);
            if (sm.find()) {
                return "诈骗类型：" + fraudType + "；风险评分：" + sm.group(1).trim();
            }
            return "诈骗类型：" + fraudType;
        }
        String compact = text.replace('\r', ' ').replace('\n', ' ').trim().replaceAll(" +", " ");
        int max = 480;
        return compact.length() > max ? compact.substring(0, max - 1) + "…" : compact;
    }

    private static final Set<String> JSON_NARRATIVE_SKIP_KEYS = Set.of(
            "code", "message", "msg", "status", "type", "id", "trace", "trace_id",
            "request_id", "timestamp", "version", "role", "index", "turn", "chunk",
            "segment_id", "duration", "sample_rate", "format", "mime", "mimetype", "model",
            // RAG 检索块：绝不能当「大模型研判正文」参与择优，否则会盖过短/空的 result
            "rag_reference", "ragreference", "rag_references", "references", "citations", "sources",
            "retrieved_chunks", "retrieved_documents", "documents", "chunks");

    /** 仅用于 {@link #firstTextDeep} 的对象子树遍历：勿把「message」等泛化键放进来，否则会漏掉合法 data.message。 */
    private static final Set<String> FIRST_TEXT_DEEP_RAG_SKIP_KEYS = Set.of(
            "rag_reference", "ragreference", "rag_references", "references", "citations", "sources",
            "retrieved_chunks", "retrieved_documents", "documents", "chunks");

    /**
     * 仅当 {@code result} 呈 ASR 时间轴形态且<strong>无可用的</strong>{@code rag_reference} 时展示（本端不要求远端改 JSON 结构）。
     */
    private static final String MODEL_OUTPUT_REJECTED_TRANSCRIPT_HINT =
            "当前模型回包中未解析到可直接展示的研判段落，且知识库未返回可引用的相似案例。"
                    + " 请结合 input_transcript（ASR 语音转写）人工核实；涉及转账、验证码或「领导/熟人急用钱」等话术务必二次确认对方身份。";

    /**
     * 从整包 JSON 中挑出「最像大模型研判正文」的字符串，避免 {@link #firstTextDeep} 无序遍历先命中字幕/元数据短串。
     */
    private static String pickBestModelNarrativeFromJson(JsonNode root) {
        if (root == null || root.isMissingNode()) {
            return null;
        }
        List<String> candidates = new ArrayList<>();
        collectJsonTextCandidates(root, 0, 6, candidates);
        Comparator<String> byQuality = Comparator.comparingInt(AntiFraudServiceImpl::narrativeQualityScore)
                .thenComparingInt(String::length);
        List<String> cleaned = candidates.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();
        // 仅保留非转写、非字幕残片的候选；若全是转写则返回 null（勿回退到「整段当正文」）
        List<String> usable = cleaned.stream()
                .filter(s -> !looksLikeAsrOrSrtTranscript(s))
                .filter(s -> !looksLikeSubtitleShrapnel(s))
                .toList();
        if (usable.isEmpty()) {
            return null;
        }
        return usable.stream().max(byQuality).orElse(null);
    }

    private static int narrativeQualityScore(String s) {
        int len = s.length();
        int score = Math.min(len * 3, 3000);
        if (looksLikeAsrOrSrtTranscript(s)) {
            return Integer.MIN_VALUE / 4;
        }
        if (s.contains("诈骗") || s.contains("风险") || s.contains("分析") || s.contains("结论")) {
            score += 500;
        }
        if (s.contains("诈骗类型") || s.contains("风险评分")) {
            score += 300;
        }
        if (looksLikeSubtitleShrapnel(s)) {
            score -= 2000;
        }
        return score;
    }

    private static void collectJsonTextCandidates(JsonNode node, int depth, int maxDepth, List<String> out) {
        if (node == null || depth > maxDepth) {
            return;
        }
        if (node.isTextual()) {
            String t = node.asText();
            if (t != null && t.length() >= 12) {
                out.add(t);
            }
            return;
        }
        if (node.isArray()) {
            for (JsonNode c : node) {
                collectJsonTextCandidates(c, depth + 1, maxDepth, out);
            }
            return;
        }
        if (node.isObject()) {
            node.fields().forEachRemaining(e -> {
                String k = e.getKey().toLowerCase(Locale.ROOT);
                if (JSON_NARRATIVE_SKIP_KEYS.contains(k)) {
                    return;
                }
                collectJsonTextCandidates(e.getValue(), depth + 1, maxDepth, out);
            });
        }
    }

    private static boolean shouldPreferExtractedNarrative(String current, String extracted) {
        if (extracted == null || extracted.isBlank()) {
            return false;
        }
        if (looksLikeAsrOrSrtTranscript(extracted) || looksLikeSubtitleShrapnel(extracted)) {
            return false;
        }
        String ex = extracted.trim();
        if (current == null || current.isBlank()) {
            return true;
        }
        String cur = current.trim();
        if (looksLikeSubtitleShrapnel(cur) && !looksLikeSubtitleShrapnel(ex)) {
            return true;
        }
        if (ex.length() >= 120 && cur.length() < ex.length() / 2) {
            return true;
        }
        return cur.length() < 48 && ex.length() >= cur.length() * 3 && ex.length() >= 80;
    }

    /**
     * 识别 WebVTT/SRT 等「语音转写 + 时间轴 + 说话人」格式；此类内容即使很长也不是大模型应输出的研判正文。
     */
    private static final Pattern SRT_STYLE_TIMESTAMP_ARROW = Pattern.compile(
            "\\d{1,2}:\\d{2}:\\d{2},\\d{3}\\s*-->\\s*\\d{1,2}:\\d{2}:\\d{2},\\d{3}",
            Pattern.MULTILINE);

    private static boolean looksLikeAsrOrSrtTranscript(String s) {
        if (s == null || s.isBlank()) {
            return false;
        }
        String t = s;
        Matcher m = SRT_STYLE_TIMESTAMP_ARROW.matcher(t);
        int arrowLines = 0;
        while (m.find()) {
            arrowLines++;
            if (arrowLines >= 2) {
                return true;
            }
        }
        boolean hasSpkTag = t.contains("[spk_") || t.contains("[spk=");
        if (arrowLines >= 1 && hasSpkTag) {
            return true;
        }
        // 常见 ASR 导出：序号 + 时间轴，如 "1 00:00:00,350 --> 00:00:00,770 [spk_0]"
        if (hasSpkTag && t.contains("-->") && Pattern.compile("\\d{1,2}:\\d{2}:\\d{2},\\d{3}").matcher(t).find()) {
            return true;
        }
        return false;
    }

    /**
     * 识别「_1]」「spk_0」等字幕/分片元数据，避免当作摘要展示。
     */
    private static boolean looksLikeSubtitleShrapnel(String s) {
        if (s == null) {
            return true;
        }
        if (looksLikeAsrOrSrtTranscript(s)) {
            return true;
        }
        String t = s.trim();
        if (t.isEmpty()) {
            return true;
        }
        if (t.length() > 200) {
            return false;
        }
        int han = countHanChars(t);
        if (han >= 28) {
            return false;
        }
        if (t.contains("诈骗类型") && t.contains("风险")) {
            return false;
        }
        if (t.matches("(?s).*(→|->|\\[spk|spk_|_{1,3}\\d+\\]).*")) {
            return true;
        }
        return t.matches("^[_\\]\\[0-9,：:\\s-]{0,18}.+") && han < 12;
    }

    private static int countHanChars(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4e00 && c <= 0x9fff) {
                n++;
            }
        }
        return n;
    }

    private static boolean isLowRiskRagLabel(String risk) {
        if (risk == null || risk.isBlank()) {
            return false;
        }
        String r = risk.replace(" ", "").toLowerCase(Locale.ROOT);
        return r.contains("无风险") || r.contains("低风险") || "safe".equals(r);
    }

    private record RagPick(String text, String risk, double sim) {}

    /**
     * 当 {@code result} 呈 ASR 时间轴形态时，用 {@code rag_reference} 拼短文案：去重、去掉与高危并存的「无风险」模板、控制条数与字数。
     */
    private static String buildSuggestionFromRagReference(JsonNode root, int maxItems, int maxCharsPerText) {
        if (root == null || root.isMissingNode()) {
            return null;
        }
        JsonNode rag = root.get("rag_reference");
        if (rag == null || !rag.isArray() || rag.isEmpty()) {
            return null;
        }
        List<RagPick> raw = new ArrayList<>();
        for (JsonNode item : rag) {
            if (item == null || !item.isObject()) {
                continue;
            }
            String text = firstText(item, "text", "content", "snippet", "case_text");
            if (text == null || text.isBlank()) {
                continue;
            }
            String risk = Optional.ofNullable(firstText(item, "risk_type", "riskType", "category", "label"))
                    .map(String::trim).orElse("");
            double sim = Optional.ofNullable(firstDouble(item, "similarity", "score", "sim")).orElse(0.0);
            raw.add(new RagPick(text.trim().replaceAll("\\s+", " "), risk, sim));
        }
        if (raw.isEmpty()) {
            return null;
        }
        boolean hasMeaningful = raw.stream().anyMatch(p -> !isLowRiskRagLabel(p.risk));
        if (hasMeaningful) {
            raw.removeIf(p -> isLowRiskRagLabel(p.risk));
        }
        LinkedHashSet<String> seenText = new LinkedHashSet<>();
        List<RagPick> unique = new ArrayList<>();
        for (RagPick p : raw) {
            if (seenText.add(p.text)) {
                unique.add(p);
            }
        }
        unique.sort(Comparator.comparingDouble(RagPick::sim).reversed());

        if (unique.isEmpty()) {
            return "请以实际对话为准：凡要求向私人账户转账、缴纳「清退/注销保证金」等，先通过官方渠道核实，勿轻信来电身份。";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【相似话术】");
        int n = 0;
        for (RagPick p : unique) {
            if (n >= maxItems) {
                break;
            }
            n++;
            if (n > 1) {
                sb.append('\n');
            }
            sb.append("〔").append(n).append("〕");
            if (!p.risk.isBlank()) {
                sb.append(p.risk);
            }
            if (p.sim > 0) {
                sb.append(String.format(Locale.ROOT, "·%.2f", p.sim));
            }
            sb.append("：").append(shorten(p.text, maxCharsPerText));
        }
        sb.append("\n勿向陌生账户转账或泄露验证码；征信/清退类务必通过官方App或网点核实。");
        return sb.toString().trim();
    }

    /**
     * 兜底：从任意 JSON 结构中提取可展示字段，避免前端拿到空 suggestion。
     */
    private FraudResponse fillFromGenericJson(FraudResponse resp, String resultJson) {
        if (resultJson == null || resultJson.isBlank()) return resp;
        try {
            JsonNode node = objectMapper.readTree(resultJson);
            String bestNarrative = repairAtfResultLeadingSpeakerTag(pickBestModelNarrativeFromJson(node));

            if (shouldPreferExtractedNarrative(resp.getSuggestion(), bestNarrative)) {
                String cleaned = sanitizeModelText(bestNarrative);
                resp.setSuggestion(cleaned);
                resp.setAtfResultRaw(bestNarrative.trim());
            }

            if (resp.getSuggestion() == null || resp.getSuggestion().isBlank()) {
                // 优先根级字符串 result（常见 {"code":200,"result":"..."}），避免 firstTextDeep 在嵌套里先命中较短字段
                String s = null;
                JsonNode rootResult = node.get("result");
                if (rootResult != null && rootResult.isTextual()) {
                    String cand = repairAtfResultLeadingSpeakerTag(rootResult.asText());
                    if (cand != null && !cand.isBlank()
                            && !looksLikeAsrOrSrtTranscript(cand)
                            && !looksLikeSubtitleShrapnel(cand)) {
                        s = cand;
                    }
                }
                if (s == null || s.isBlank()) {
                    s = firstTextDeep(node, 4,
                            "suggestion", "advice", "message", "analysis", "recommendation", "reply", "answer",
                            "result"
                    );
                }
                if (s != null) {
                    s = repairAtfResultLeadingSpeakerTag(s);
                }
                if (s != null && (looksLikeAsrOrSrtTranscript(s) || looksLikeSubtitleShrapnel(s))) {
                    s = null;
                }
                if ((s == null || s.isBlank()) && bestNarrative != null) {
                    s = bestNarrative;
                }
                if (s != null && !s.isBlank()) {
                    resp.setAtfResultRaw(s.trim());
                }
                s = sanitizeModelText(s);
                if (s != null && !s.isBlank()) resp.setSuggestion(s);
            }

            if (shouldPreferExtractedNarrative(resp.getSuggestion(), bestNarrative)) {
                String cleaned = sanitizeModelText(bestNarrative);
                resp.setSuggestion(cleaned);
                if (resp.getAtfResultRaw() == null || resp.getAtfResultRaw().isBlank()) {
                    resp.setAtfResultRaw(bestNarrative.trim());
                }
            }
            // 仅根级 result 为 ASR 时间轴形态、且未能解析出其它正文时：优先用 rag_reference 拼展示稿
            if (resp.getSuggestion() == null || resp.getSuggestion().isBlank()) {
                JsonNode rawResult = node.get("result");
                if (rawResult != null && rawResult.isTextual()) {
                    String rt = rawResult.asText();
                    if (rt != null && !rt.isBlank() && looksLikeAsrOrSrtTranscript(rt)) {
                        resp.setAtfResultRaw(rt.trim());
                        String ragBody = buildSuggestionFromRagReference(node, 2, 90);
                        if (ragBody != null && !ragBody.isBlank()) {
                            resp.setSuggestion(ragBody);
                        } else {
                            resp.setSuggestion(MODEL_OUTPUT_REJECTED_TRANSCRIPT_HINT);
                        }
                    }
                }
            }
            if (resp.getEvidence() == null || resp.getEvidence().isBlank()) {
                String e = firstTextDeep(node, 4, "evidence", "reason", "reasons", "explain", "explanation");
                if (e != null && !e.isBlank()) resp.setEvidence(e);
            }
            if (resp.getRiskLevel() == null || resp.getRiskLevel().isBlank()) {
                // 不要把 result 当作 riskLevel（result 是自然语言）
                String rl = firstTextDeep(node, 3, "risk_level", "riskLevel", "label");
                if (rl != null && !rl.isBlank()) resp.setRiskLevel(rl);
            }
            if (resp.getNextAction() == null || resp.getNextAction().isBlank()) {
                String na = firstTextDeep(node, 3, "next_action", "nextAction", "action");
                if (na != null && !na.isBlank()) resp.setNextAction(na);
            }

            // 最后防线：suggestion 仍为 ASR/SRT 形态时，用 rag_reference 兜底展示；仅无 RAG 时才用系统提示
            if (resp.getSuggestion() != null && looksLikeAsrOrSrtTranscript(resp.getSuggestion())) {
                String ragBody = buildSuggestionFromRagReference(node, 2, 90);
                if (ragBody != null && !ragBody.isBlank()) {
                    log.info("【大模型回包】suggestion 呈 ASR/SRT 形态（{} 字），已改用 rag_reference 生成研判展示",
                            resp.getSuggestion().length());
                    if (resp.getAtfResultRaw() == null || resp.getAtfResultRaw().isBlank()) {
                        resp.setAtfResultRaw(resp.getSuggestion().trim());
                    }
                    resp.setSuggestion(ragBody);
                } else {
                    log.warn("【大模型回包】suggestion 疑似 ASR/SRT 转写（{} 字）且无 rag_reference 可用",
                            resp.getSuggestion().length());
                    if (resp.getAtfResultRaw() == null || resp.getAtfResultRaw().isBlank()) {
                        resp.setAtfResultRaw(resp.getSuggestion().trim());
                    }
                    resp.setSuggestion(MODEL_OUTPUT_REJECTED_TRANSCRIPT_HINT);
                }
            }

            // 若大模型未给置信度或给得过低：用语义关键词抬权（含冒充公检法/经侦等话术，避免仅依赖「转账」二字）
            if (resp.getSuggestion() != null) {
                String text = resp.getSuggestion();
                int ap = text.indexOf("分析过程");
                String scan = ap >= 0 ? text.substring(ap) : text;
                String t = scan.toLowerCase(Locale.ROOT);
                boolean legacyHigh = containsAny(t,
                        "银行卡", "身份证", "验证码", "转账", "转款", "汇款", "二维码", "补助", "审核通过",
                        "安全账户", "刷流水", "点击链接", "网贷", "刷单", "密码", "验证码");
                boolean impersonation = containsAny(t,
                        "公安局", "派出所", "刑侦", "经侦", "支队", "传唤", "拘传", "洗钱", "涉嫌犯罪",
                        "立案调查", "协查", "通缉", "逮捕令", "笔录", "保密案件", "转这笔钱", "转到安全");
                if (legacyHigh || impersonation) {
                    if (resp.getConfidence() < 0.82) {
                        resp.setConfidence(0.82);
                    }
                    resp.setFraud(true);
                } else if (resp.getConfidence() == 0.0) {
                    resp.setConfidence(0.2);
                }
            }

            // 反向兜底：如果识别/分析正文明确写“无风险”，不要被关键词误判成高风险
            String s = resp.getSuggestion();
            if (s != null) {
                String st = s.replace(" ", "").replace("\n", "");
                if (st.contains("诈骗类型：无风险") || st.contains("诈骗类型:无风险") || st.contains("无风险")) {
                    resp.setFraud(false);
                    // 保留一个较低置信度，避免动态分被拉高
                    if (resp.getConfidence() > 0.3) {
                        resp.setConfidence(0.2);
                    }
                    // 同时给个更明确的风险等级，便于前端展示
                    if (resp.getRiskLevel() == null || resp.getRiskLevel().isBlank()) {
                        resp.setRiskLevel("SAFE");
                    }
                }
            }

            // 与接口根字段 result 对齐的原文（供审计）；与 suggestion 上可能做的说话人标签修复无关
            JsonNode apiResultNode = node.get("result");
            if (apiResultNode != null && apiResultNode.isTextual()) {
                String rawResult = apiResultNode.asText();
                if (rawResult != null && !rawResult.isBlank()) {
                    resp.setAtfResultRaw(rawResult.trim());
                }
            }
        } catch (Exception ignore) {
            // 兜底失败不影响主流程
        }
        return resp;
    }

    /**
     * 部分网关会吃掉 {@code [sp} 前缀，使 {@code result} 以 {@code k_0]} 开头；补全为常见说话人标签前缀。
     */
    private static String repairAtfResultLeadingSpeakerTag(String s) {
        if (s == null || s.isBlank()) {
            return s;
        }
        String t = s.trim();
        if (t.matches("^k_\\d+\\].*")) {
            return "[sp" + t;
        }
        return s;
    }

    /**
     * 清洗大模型返回正文中的思考标签壳子（不含业务语义改写）。
     */
    private static String sanitizeModelText(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        t = t.replace("<think>", "").replace("</think>", "");
        t = t.replace("<thinking>", "").replace("</thinking>", "");
        t = t.replaceAll("\\n{4,}", "\n\n\n");
        t = t.replace("\r\n", "\n").replace('\r', '\n').trim();
        return t;
    }

    private static boolean containsAny(String source, String... keywords) {
        if (source == null) return false;
        for (String k : keywords) {
            if (k != null && !k.isBlank() && source.contains(k.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static String firstTextDeep(JsonNode node, int maxDepth, String... keys) {
        if (node == null || maxDepth < 0) return null;
        // 直接 key 命中（空白串视为未命中）
        for (String k : keys) {
            JsonNode v = node.get(k);
            if (v != null && v.isTextual()) {
                String tx = v.asText();
                if (tx != null && !tx.isBlank()) {
                    return tx;
                }
            }
        }
        // 常见包装：data/result/response/output
        for (String wrap : new String[]{"data", "result", "response", "output"}) {
            JsonNode w = node.get(wrap);
            if (w != null) {
                String t = firstTextDeep(w, maxDepth - 1, keys);
                if (t != null && !t.isBlank()) {
                    return t;
                }
            }
        }
        // 遍历子节点（限制深度；跳过 RAG 等键，避免 suggestion 变成检索案例原文）
        if (maxDepth == 0) return null;
        if (node.isObject()) {
            Iterator<Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Entry<String, JsonNode> e = it.next();
                if (FIRST_TEXT_DEEP_RAG_SKIP_KEYS.contains(e.getKey().toLowerCase(Locale.ROOT))) {
                    continue;
                }
                String t = firstTextDeep(e.getValue(), maxDepth - 1, keys);
                if (t != null && !t.isBlank()) {
                    return t;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                String t = firstTextDeep(child, maxDepth - 1, keys);
                if (t != null && !t.isBlank()) {
                    return t;
                }
            }
        }
        return null;
    }

    private static String mergeSuggestion(String decisionText, String modelSuggestion) {
        if (modelSuggestion == null || modelSuggestion.isBlank()) return decisionText;
        String ms = modelSuggestion.trim();
        // 可能含长段语音识别 + 模型结论，上限放宽避免合并后被截断
        int max = 50_000;
        if (ms.length() > max) {
            ms = ms.substring(0, max);
        }
        return decisionText + "（模型建议：" + ms + "）";
    }

    private static String shorten(String s, int maxLen) {
        if (s == null) return null;
        String t = s.replace("\r", " ").replace("\n", " ").trim();
        if (t.length() <= maxLen) return t;
        return t.substring(0, maxLen);
    }

    private static void sleepBackoff(int attempt) {
        try {
            long ms = (long) (200L * Math.pow(2, attempt - 1));
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static Double firstDouble(JsonNode node, String... keys) {
        if (node == null) return null;
        for (String k : keys) {
            JsonNode v = node.get(k);
            if (v != null && v.isNumber()) return v.asDouble();
        }
        return null;
    }

    private static String firstText(JsonNode node, String... keys) {
        if (node == null) return null;
        for (String k : keys) {
            JsonNode v = node.get(k);
            if (v != null && v.isTextual()) return v.asText();
        }
        return null;
    }

    private void saveToDatabase(FraudRequest request, FraudResponse response, double score,
                                String sessionId, String inputText, String userId, String deviceId,
                                Map<String, Object> etlPayload) {
        try {
            String safeUserId = userId == null ? "" : userId;
            String subtitleForDb = firstPayloadString(etlPayload, "asr_subtitle_for_storage", "asrSubtitleForStorage");
            String persistedInput = inputText;
            if (subtitleForDb != null && !subtitleForDb.isBlank()) {
                String llmPart = inputText == null ? "" : inputText.trim();
                persistedInput = "【ASR·字幕表（归档）】\n" + subtitleForDb.trim()
                        + (llmPart.isEmpty() ? "" : "\n\n【送入研判的合并文本】\n" + llmPart);
            }
            String contentForCheck = truncate(persistedInput, 255);
            boolean isDuplicate = logRepository.existsByUserIdAndInputContentAndCreateTimeAfter(
                    safeUserId, contentForCheck, LocalDateTime.now().minusSeconds(10));

            if (isDuplicate) {
                log.warn("⚠️ 【防重拦截】检测到 10秒内 重复日志，已忽略写入 | User: {}", userId);
                return;
            }

            DetectionLogEntity logEntity = DetectionLogEntity.builder()
                    .sessionId(sessionId)
                    .userId(userId)
                    .deviceId(deviceId)
                    .sourceType(request.getSourceType())
                    .packageName(request.getPackageName())
                    .inputContent(truncate(persistedInput, 2000))
                    .isFraud(response.isFraud())
                    .riskLevel(response.getRiskLevel())
                    .riskScore(score)
                    .evidence(response.getEvidence())
                    .suggestion(response.getSuggestion())
                    .createTime(LocalDateTime.now())
                    .build();

            logRepository.save(logEntity);
            log.debug("✅ 数据库写入成功: 检测日志保存完成, LogId: {}", logEntity.getId());
        } catch (Exception e) {
            log.error("【数据库】检测日志写入失败, sessionId: {}, error: {}", sessionId, e.getMessage(), e);
        }
    }

    private void createAlertLog(String userId, double score, String action, String message) {
        try {
            AlertLogEntity alertLog = new AlertLogEntity();
            alertLog.setUserId(userId);
            alertLog.setRiskScore(score);
            alertLog.setActionTaken(action);
            alertLog.setRiskContent(message);
            alertLog.setCreateTime(LocalDateTime.now());
            alertLogRepository.save(alertLog);
            log.info("✅ 预警记录已生成: 用户[{}] 分数[{}] 动作[{}]", userId, score, action);
        } catch (Exception e) {
            log.error("❌ 记录预警日志失败", e);
        }
    }

    private String truncate(String str, int maxLen) {
        if (str == null) return null;
        return str.length() > maxLen ? str.substring(0, maxLen) : str;
    }
}
