package org.myitcode.antifraud_web.service.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.IntegrationsConfig;
import org.myitcode.antifraud_web.config.ModelConfig;
import org.myitcode.antifraud_web.dto.req.FraudRequest;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.dto.model.AvSyncReport;
import org.myitcode.antifraud_web.dto.model.AvSyncSegment;
import org.myitcode.antifraud_web.dto.model.LongTermMemory;
import org.myitcode.antifraud_web.dto.model.ModelInputContext;
import org.myitcode.antifraud_web.dto.model.VideoTimelineEvent;
import org.myitcode.antifraud_web.util.AudioBase64Sanitizer;
import org.myitcode.antifraud_web.util.SensitiveDataMasker;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriComponentsBuilder;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

import javax.imageio.ImageIO;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 反诈数据清洗与转换服务 (ETL)
 * 职责：
 * 1. 提取文本：用户直接输入、{@code integrations.ocr} 图片抽字、{@code integrations.asr}（ASR 语音转文字）。
 * 2. 构建模型上下文 (ModelInputContext)。
 * 3. 处理多媒体文件（Base64 编码）。
 * 4. 深度伪造 (Deepfake) 检测。
 * 5. 视频：单次请求内抽音频→ASR 转写、关键帧→OCR+DF，与附带图片 OCR 合并为一条 {@code finalInputText}，供后续 CNN 初筛与通用大模型研判。
 */
@Slf4j
@Component
public class FraudETLService {

    private final RestTemplate recognitionRestTemplate;
    private final RestTemplate deepfakeRestTemplate;
    private final ObjectMapper objectMapper;
    private final ModelConfig modelConfig;
    private final IntegrationsConfig integrationsConfig;
    private final VideoProcessingService videoProcessingService;
    private final AudioVisualSyncService audioVisualSyncService;
    private final SemanticDriftDetectionService semanticDriftDetectionService;

    public FraudETLService(
            @Qualifier("recognitionRestTemplate") RestTemplate recognitionRestTemplate,
            @Qualifier("deepfakeRestTemplate") RestTemplate deepfakeRestTemplate,
            ObjectMapper objectMapper,
            ModelConfig modelConfig,
            IntegrationsConfig integrationsConfig,
            VideoProcessingService videoProcessingService,
            AudioVisualSyncService audioVisualSyncService,
            SemanticDriftDetectionService semanticDriftDetectionService
    ) {
        this.recognitionRestTemplate = recognitionRestTemplate;
        this.deepfakeRestTemplate = deepfakeRestTemplate;
        this.objectMapper = objectMapper;
        this.modelConfig = modelConfig;
        this.integrationsConfig = integrationsConfig;
        this.videoProcessingService = videoProcessingService;
        this.audioVisualSyncService = audioVisualSyncService;
        this.semanticDriftDetectionService = semanticDriftDetectionService;
    }

    /** ASR 语音→文字 HTTP 路径，相对 {@code model.service.url}（{@code integrations.asr.recognize-path}）。 */
    private String asrRecognizePath() {
        IntegrationsConfig.Asr a = integrationsConfig.getAsr();
        if (a == null || a.getRecognizePath() == null || a.getRecognizePath().isBlank()) {
            return "/asr/recognize";
        }
        String p = a.getRecognizePath().trim();
        return p.startsWith("/") ? p : "/" + p;
    }

    /** 图片 OCR HTTP 路径，相对 {@code model.service.url}（{@code integrations.ocr.extract-path}）。 */
    private String ocrExtractPath() {
        IntegrationsConfig.Ocr o = integrationsConfig.getOcr();
        if (o == null || o.getExtractPath() == null || o.getExtractPath().isBlank()) {
            return "/ocr/extract";
        }
        String p = o.getExtractPath().trim();
        return p.startsWith("/") ? p : "/" + p;
    }

    private boolean isAsrRecognizeEndpoint(String endpoint) {
        if (endpoint == null) {
            return false;
        }
        return endpoint.equals(asrRecognizePath()) || endpoint.toLowerCase(Locale.ROOT).contains("asr");
    }

    private boolean isOcrExtractEndpoint(String endpoint) {
        if (endpoint == null) {
            return false;
        }
        String low = endpoint.toLowerCase(Locale.ROOT);
        return endpoint.equals(ocrExtractPath()) || low.contains("ocr");
    }

    /**
     * 主入口：提取并转换数据
     */
    public Map<String, Object> extractAndTransform(FraudRequest request, List<LongTermMemory> longTermMemories) throws Exception {
        return extractAndTransform(request, longTermMemories, null, null);
    }

    public Map<String, Object> extractAndTransform(
            FraudRequest request,
            List<LongTermMemory> longTermMemories,
            String profileDriftWarning,
            List<String> profileBaselineHints) throws Exception {
        boolean videoIngested = false;
        ModelInputContext context = ModelInputContext.builder()
                .userId(request.getUserId())
                .sessionId(request.getSessionId())
                .userRole(request.getUserRole())
                .finalInputText("")
                .conversationHistory(filterMediaPlaceholdersForModel(request.getContextHistory()))
                .timestamp(System.currentTimeMillis())
                .packageName(request.getPackageName())
                .build();

        applyLongTermMemoryHints(context, longTermMemories, profileDriftWarning, profileBaselineHints);

        if (hasVideoPayload(request)) {
            try {
                processVideoIngest(request, context);
                videoIngested = true;
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                log.error("【ETL】视频解析失败", e);
                throw new BusinessException(400, "视频处理失败，请确认已上传有效视频且服务器已安装 ffmpeg：" + e.getMessage(), e);
            }
        }

        ImageSemanticKind imageKind = ImageSemanticKind.UNKNOWN;
        if (!videoIngested) {
            imageKind = resolveImageSemanticKind(request);
            if (imageKind == ImageSemanticKind.TEXT_LIKE || imageKind == ImageSemanticKind.PORTRAIT_LIKE) {
                context.setImageSemanticKind(imageKind.name());
            }
            context.setFinalInputText(extractText(request, imageKind, context));
        }

        handleMediaData(request, context, videoIngested, imageKind);
        augmentFinalInputWithParallelMedia(request, context, videoIngested);
        maybeAutoPortraitFromWeakImageOcr(request, context, videoIngested, imageKind);

        applyRealtimeSemanticDrift(request, context);

        return objectMapper.convertValue(context, new TypeReference<Map<String, Object>>() {});
    }

    /**
     * ETL 完成后用 {@code finalInputText} 与约半年前记忆/快照向量做实时偏离检测。
     */
    private void applyRealtimeSemanticDrift(FraudRequest request, ModelInputContext context) {
        if (request == null || context == null) {
            return;
        }
        String userId = request.getUserId();
        String input = context.getFinalInputText();
        semanticDriftDetectionService.detectInputVsHistoricalBaseline(userId, input).ifPresent(drift -> {
            context.setSemanticDriftScore(drift.driftScore());
            context.setSemanticDriftSimilarity(drift.similarity());
            context.setSemanticDriftBaselineRef(drift.baselineReference());
            if (drift.isAlert()) {
                context.setSemanticDriftWarning(drift.warningMessage());
                if (context.getLongTermMemoryHints() == null) {
                    context.setLongTermMemoryHints(new ArrayList<>());
                }
                context.getLongTermMemoryHints().add(0, drift.warningMessage());
            }
        });
    }

    private static void applyLongTermMemoryHints(
            ModelInputContext context,
            List<LongTermMemory> memories,
            String profileDriftWarning,
            List<String> profileBaselineHints) {
        if (context == null) {
            return;
        }
        if (profileBaselineHints != null && !profileBaselineHints.isEmpty()) {
            context.setProfileBaselineHints(profileBaselineHints.stream().limit(2).toList());
        }
        if (profileDriftWarning != null && !profileDriftWarning.isBlank()) {
            context.getLongTermMemoryHints().add(profileDriftWarning.trim());
        }
        if (memories == null || memories.isEmpty()) {
            return;
        }
        List<LongTermMemory> sorted = new ArrayList<>(memories);
        sorted.sort(Comparator
                .comparing((LongTermMemory m) -> m.getEffectiveImpact() != null ? m.getEffectiveImpact() : m.getImpactScore())
                .reversed());
        List<String> lines = new ArrayList<>(context.getLongTermMemoryHints());
        int maxLines = 16;
        int maxSummaryChars = 200;
        for (LongTermMemory m : sorted) {
            if (lines.size() >= maxLines) {
                break;
            }
            if (m == null) {
                continue;
            }
            String tier = m.getMemoryTier() != null ? m.getMemoryTier() : "MEM";
            String type = m.getEventType() != null ? m.getEventType() : "EVENT";
            String sum = m.getSummary() != null ? m.getSummary() : "";
            if (sum.length() > maxSummaryChars) {
                sum = sum.substring(0, maxSummaryChars) + "…";
            }
            String ts = m.getEventTimestamp() != null ? m.getEventTimestamp().toString() : "";
            double eff = m.getEffectiveImpact() != null ? m.getEffectiveImpact() : m.getImpactScore();
            lines.add(String.format(Locale.ROOT, "[%s|%s|w=%.2f] %s: %s", tier, ts, eff, type, sum));
        }
        context.setLongTermMemoryHints(lines);
    }

    private boolean hasVideoPayload(FraudRequest request) {
        if (request == null) {
            return false;
        }
        if (request.getVideoData() != null && !request.getVideoData().isEmpty()) {
            return true;
        }
        return request.getVideoBase64() != null && !request.getVideoBase64().isBlank();
    }

    private void processVideoIngest(FraudRequest request, ModelInputContext context) throws Exception {
        byte[] videoBytes = readVideoFileBytes(request);
        String fname = request.getVideoData() != null && !request.getVideoData().isEmpty()
                ? request.getVideoData().getOriginalFilename()
                : "upload.mp4";
        VideoProcessingService.VideoExtractResult ex = videoProcessingService.extract(videoBytes, fname);

        VideoProcessingService.VideoMetadata meta = ex.metadata();
        List<VideoProcessingService.TimedFrame> frames =
                ex.frames() == null ? List.of() : ex.frames();
        List<VideoTimelineEvent> events = new ArrayList<>();

        if (meta != null) {
            context.setVideoDurationSec(meta.durationSec());
            context.setVideoFps(meta.fps());
            context.setVideoFrameCount(meta.estimatedFrameCount());
        }
        context.setVideoSampledFrameCount(frames.size());

        String asrText = "";
        if (ex.audioWavBytes() != null && ex.audioWavBytes().length > 0) {
            asrText = callAsrForLlmWithOptionalSubtitleStorage(ex.audioWavBytes(), "clip.wav", context);
            if (asrText == null) {
                asrText = "";
            }
            if (!isRemoteExtractionNoise(asrText)) {
                events.add(timelineEvent(0.0, durationOrNull(meta), null,
                        "ASR_TRANSCRIPT", "INFO", "视频语音转写", previewTimelineText(asrText), null, null));
            }
        } else {
            events.add(timelineEvent(0.0, durationOrNull(meta), null,
                    "NO_AUDIO", "WARN", "视频无可用音轨", "未抽取到可用于 ASR 的音频，无法生成语音时间轴。", null, null));
        }

        String ocrTimeline = collectVideoFrameOcrEvents(frames, events, meta);
        AvSyncReport avSyncReport = audioVisualSyncService.analyze(
                videoBytes, fname, asrText, context.getAsrSubtitleForStorage());
        applyAvSyncReportToContextAndTimeline(avSyncReport, context, events, meta);

        context.setRawImageBase64(AudioBase64Sanitizer.encodeFileBytesToPureBase64(ex.framePngBytes()));
        List<byte[]> frameBytes = frames.stream()
                .map(VideoProcessingService.TimedFrame::pngBytes)
                .filter(b -> b != null && b.length > 0)
                .toList();
        if (frameBytes.size() > 1) {
            applyMultiFrameDeepfakeToContext(frameBytes, context);
        } else {
            applyFacePipelineToContext(ex.framePngBytes(), context);
            context.setDeepfakeFrameCount(1);
            context.setDeepfakeFlaggedFrames(Boolean.TRUE.equals(context.getDeepfakeResult()) ? 1 : 0);
            context.setDeepfakeAggregateNote("视频代表帧已执行深伪检测；语音已转写。");
        }
        appendDeepfakeTimelineEvent(context, events, meta);

        String evidenceSummary = buildVideoEvidenceSummary(context, asrText, ocrTimeline, events);
        context.setVideoEvidenceSummary(evidenceSummary);
        context.setVideoTimelineEvents(events);

        StringBuilder sb = new StringBuilder();
        String user = Optional.ofNullable(request.getText()).map(String::trim).orElse("");
        if (!user.isBlank()) {
            sb.append(user).append("\n\n");
        }
        sb.append("【视频语音转写】\n")
                .append(asrText == null || asrText.isBlank() ? "未提取到可用语音文本" : asrText.trim())
                .append("\n\n");
        sb.append("【视频帧 OCR 时间轴】\n")
                .append(ocrTimeline == null || ocrTimeline.isBlank() ? "未提取到可用视频帧文字" : ocrTimeline.trim())
                .append("\n\n");
        sb.append("【视频时间轴证据摘要】\n").append(evidenceSummary);

        appendExtraImageOcrIfPresent(request, sb);

        context.setFinalInputText(sb.toString().trim());
    }

    private void applyAvSyncReportToContextAndTimeline(
            AvSyncReport report,
            ModelInputContext context,
            List<VideoTimelineEvent> events,
            VideoProcessingService.VideoMetadata meta) {
        if (context == null) {
            return;
        }
        AvSyncReport r = report == null ? AvSyncReport.unknown("音画同步模型未返回结果。") : report;
        String status = r.getStatus() == null || r.getStatus().isBlank() ? "UNKNOWN" : r.getStatus().trim().toUpperCase(Locale.ROOT);
        context.setAvSyncStatus(status);
        context.setAvSyncScore(r.getOverallScore());
        context.setAvSyncMaxOffsetMs(r.getMaxOffsetMs());
        context.setAvSyncReason(r.getReason());
        context.setAvSyncSuspectSegments(r.getSuspectSegments() == null ? new ArrayList<>() : r.getSuspectSegments());

        if (events == null) {
            return;
        }
        List<AvSyncSegment> segments = r.getSuspectSegments();
        if ("SUSPECT".equals(status) && segments != null && !segments.isEmpty()) {
            for (AvSyncSegment seg : segments) {
                if (seg == null) {
                    continue;
                }
                Double start = seg.getStartSec() != null ? seg.getStartSec() : 0.0;
                Double end = seg.getEndSec() != null ? seg.getEndSec() : frameEndSec(start, meta);
                String detail = seg.getReason();
                if (detail == null || detail.isBlank()) {
                    detail = String.format(Locale.ROOT, "音画同步可疑，offset=%.2fms，sync_score=%.4f",
                            seg.getOffsetMs() == null ? 0.0 : seg.getOffsetMs(),
                            seg.getSyncScore() == null ? 0.0 : seg.getSyncScore());
                }
                events.add(timelineEvent(start, end, start,
                        "AV_SYNC_SUSPECT", "HIGH", "音画同步异常", detail, null, seg.getSyncScore()));
            }
            return;
        }

        String type = "OK".equals(status) ? "AV_SYNC_OK" : "AV_SYNC_UNKNOWN";
        String severity = "OK".equals(status) ? "INFO" : "WARN";
        String title = "OK".equals(status) ? "音画同步检测通过" : "音画同步状态未知";
        String detail = r.getReason() == null || r.getReason().isBlank() ? "音画同步状态未知。" : r.getReason();
        events.add(timelineEvent(0.0, durationOrNull(meta), null,
                type, severity, title, detail, null, r.getOverallScore()));
    }

    private String collectVideoFrameOcrEvents(
            List<VideoProcessingService.TimedFrame> frames,
            List<VideoTimelineEvent> events,
            VideoProcessingService.VideoMetadata meta) {
        if (frames == null || frames.isEmpty()) {
            return "";
        }
        StringBuilder ocrTimeline = new StringBuilder();
        for (int i = 0; i < frames.size(); i++) {
            VideoProcessingService.TimedFrame frame = frames.get(i);
            if (frame == null || frame.pngBytes() == null || frame.pngBytes().length == 0) {
                continue;
            }
            String ocr = callRemoteServiceBytes(frame.pngBytes(),
                    String.format(Locale.ROOT, "video_frame_%03d.png", i), ocrExtractPath());
            if (isRemoteExtractionNoise(ocr)) {
                continue;
            }
            String clean = ocr.trim();
            if (clean.isBlank()) {
                continue;
            }
            if (ocrTimeline.length() > 0) {
                ocrTimeline.append('\n');
            }
            ocrTimeline.append(String.format(Locale.ROOT, "[t=%.3fs] %s", frame.timestampSec(), clean));
            events.add(timelineEvent(frame.timestampSec(), frameEndSec(frame.timestampSec(), meta), frame.timestampSec(),
                    "OCR_TEXT", "INFO", "视频帧 OCR", previewTimelineText(clean), i, null));
        }
        return ocrTimeline.toString();
    }

    private void appendDeepfakeTimelineEvent(
            ModelInputContext context,
            List<VideoTimelineEvent> events,
            VideoProcessingService.VideoMetadata meta) {
        if (context == null || events == null) {
            return;
        }
        Integer frameCount = context.getDeepfakeFrameCount();
        if (frameCount == null || frameCount <= 0) {
            return;
        }
        boolean detected = Boolean.TRUE.equals(context.getDeepfakeResult());
        Double score = context.getDeepfakeSyntheticProb() != null
                ? context.getDeepfakeSyntheticProb()
                : context.getDeepfakeConfidence();
        Integer flagged = context.getDeepfakeFlaggedFrames();
        String detail = String.format(Locale.ROOT,
                "送检帧数=%d，疑似伪造帧数=%d，伪造倾向分=%.4f。%s",
                frameCount,
                flagged == null ? 0 : flagged,
                score == null ? 0.0 : score,
                context.getDeepfakeAggregateNote() == null ? "" : context.getDeepfakeAggregateNote());
        events.add(timelineEvent(0.0, durationOrNull(meta), null,
                "DEEPFAKE_AGGREGATE",
                detected ? "HIGH" : "INFO",
                detected ? "视频深伪风险" : "视频深伪检测",
                detail.trim(),
                null,
                score));
    }

    private static String buildVideoEvidenceSummary(
            ModelInputContext context,
            String asrText,
            String ocrTimeline,
            List<VideoTimelineEvent> events) {
        int ocrEvents = 0;
        int asrEvents = 0;
        int highEvents = 0;
        if (events != null) {
            for (VideoTimelineEvent event : events) {
                if (event == null) {
                    continue;
                }
                if ("OCR_TEXT".equals(event.getType())) {
                    ocrEvents++;
                }
                if ("ASR_TRANSCRIPT".equals(event.getType())) {
                    asrEvents++;
                }
                if ("HIGH".equalsIgnoreCase(event.getSeverity())) {
                    highEvents++;
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        if (context.getVideoDurationSec() != null) {
            sb.append(String.format(Locale.ROOT, "视频时长 %.2fs；", context.getVideoDurationSec()));
        }
        sb.append(String.format(Locale.ROOT, "抽样帧 %d 帧；",
                context.getVideoSampledFrameCount() == null ? 0 : context.getVideoSampledFrameCount()));
        sb.append(String.format(Locale.ROOT, "ASR事件 %d 个；OCR命中 %d 帧；高危事件 %d 个；",
                asrEvents, ocrEvents, highEvents));
        if (context.getDeepfakeFrameCount() != null) {
            sb.append(String.format(Locale.ROOT, "深伪送检 %d 帧，疑似 %d 帧。",
                    context.getDeepfakeFrameCount(),
                    context.getDeepfakeFlaggedFrames() == null ? 0 : context.getDeepfakeFlaggedFrames()));
        }
        if (context.getAvSyncStatus() != null) {
            sb.append(String.format(Locale.ROOT, " 音画同步=%s", context.getAvSyncStatus()));
            if (context.getAvSyncScore() != null) {
                sb.append(String.format(Locale.ROOT, "，score=%.4f", context.getAvSyncScore()));
            }
            if (context.getAvSyncMaxOffsetMs() != null) {
                sb.append(String.format(Locale.ROOT, "，max_offset=%.2fms", context.getAvSyncMaxOffsetMs()));
            }
            sb.append("。");
        }
        if (asrText == null || asrText.isBlank()) {
            sb.append(" 语音文本为空。");
        }
        if (ocrTimeline == null || ocrTimeline.isBlank()) {
            sb.append(" 视频帧 OCR 未命中可用文字。");
        }
        return sb.toString().trim();
    }

    private static VideoTimelineEvent timelineEvent(
            Double startSec,
            Double endSec,
            Double timestampSec,
            String type,
            String severity,
            String title,
            String detail,
            Integer frameIndex,
            Double score) {
        return VideoTimelineEvent.builder()
                .startSec(startSec)
                .endSec(endSec)
                .timestampSec(timestampSec)
                .type(type)
                .severity(severity)
                .title(title)
                .detail(detail)
                .frameIndex(frameIndex)
                .score(score)
                .build();
    }

    private static Double durationOrNull(VideoProcessingService.VideoMetadata meta) {
        return meta == null ? null : meta.durationSec();
    }

    private static Double frameEndSec(double startSec, VideoProcessingService.VideoMetadata meta) {
        double end = startSec + 0.5;
        if (meta != null && meta.durationSec() != null && meta.durationSec() > 0.0) {
            end = Math.min(end, meta.durationSec());
        }
        return Math.max(startSec, end);
    }

    private static String previewTimelineText(String text) {
        if (text == null) {
            return "";
        }
        String s = text.replace('\r', '\n').replaceAll("\\s+", " ").trim();
        int max = 180;
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }

    private void appendExtraImageOcrIfPresent(FraudRequest request, StringBuilder sb) throws Exception {
        if (request.getImageData() != null && !request.getImageData().isEmpty()) {
            byte[] extra = AudioBase64Sanitizer.toCanonicalAudioFileBytes(request.getImageData().getBytes());
            String name = request.getImageData().getOriginalFilename();
            String extraOcr = callRemoteServiceBytes(extra, name != null && !name.isBlank() ? name : "extra.png", ocrExtractPath());
            if (extraOcr != null && !extraOcr.isBlank()) {
                sb.append("\n\n【附带图片 OCR】\n").append(extraOcr.trim());
            }
            return;
        }
        byte[] extraB64 = AudioBase64Sanitizer.parseAudioFieldToFileBytes(request.getImageBase64());
        if (extraB64 != null && extraB64.length > 0) {
            String extraOcr = callRemoteServiceBytes(extraB64, "extra.png", ocrExtractPath());
            if (extraOcr != null && !extraOcr.isBlank()) {
                sb.append("\n\n【附带图片 OCR】\n").append(extraOcr.trim());
            }
        }
    }

    private byte[] readVideoFileBytes(FraudRequest request) throws IOException {
        if (request.getVideoData() != null && !request.getVideoData().isEmpty()) {
            return AudioBase64Sanitizer.toCanonicalAudioFileBytes(request.getVideoData().getBytes());
        }
        byte[] fromB64 = AudioBase64Sanitizer.parseAudioFieldToFileBytes(request.getVideoBase64());
        if (fromB64 == null || fromB64.length == 0) {
            throw new IOException("未读取到视频字节");
        }
        return fromB64;
    }

    /**
     * 会话历史中的 [IMAGE]/[AUDIO] 仅用于前端时间线占位，不应作为用户文本送入大模型。
     */
    private static List<String> filterMediaPlaceholdersForModel(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        List<String> out = new ArrayList<>(raw.size());
        for (String s : raw) {
            if (s == null || s.isBlank()) {
                continue;
            }
            String t = s.trim();
            if ("[IMAGE]".equals(t) || "[AUDIO]".equals(t)) {
                continue;
            }
            out.add(t);
        }
        return out.isEmpty() ? Collections.emptyList() : out;
    }

    /**
     * 人像 / 深伪专用输入类型（与含文字的 {@code IMAGE} 区分，避免误走 OCR 导致异常或无意义文本）。
     */
    private static boolean isPortraitDeepfakeInputType(String rawInputType) {
        if (rawInputType == null || rawInputType.isBlank()) {
            return false;
        }
        String u = rawInputType.trim().toUpperCase(Locale.ROOT);
        return switch (u) {
            case "FACE_IMAGE", "FACE", "PORTRAIT", "FACE_PORTRAIT",
                 "FACE_DEEPFAKE", "DEEPFAKE_PORTRAIT", "DEEPFAKE_FACE" -> true;
            default -> false;
        };
    }

    /**
     * 单张 {@code IMAGE} 主图：本地初判「文本截图 vs 肖像」，供 OCR / 深伪分流（无显式人像附件时）。
     */
    private enum ImageSemanticKind {
        TEXT_LIKE,
        PORTRAIT_LIKE,
        UNKNOWN
    }

    private ImageSemanticKind resolveImageSemanticKind(FraudRequest request) {
        if (request == null) {
            return ImageSemanticKind.UNKNOWN;
        }
        if (isPortraitDeepfakeInputType(request.getInputType())) {
            return ImageSemanticKind.UNKNOWN;
        }
        String it = Optional.ofNullable(request.getInputType()).map(s -> s.trim().toUpperCase(Locale.ROOT)).orElse("");
        if (!"IMAGE".equals(it)) {
            return ImageSemanticKind.UNKNOWN;
        }
        if (hasExplicitFaceAttachment(request)) {
            return ImageSemanticKind.UNKNOWN;
        }
        try {
            byte[] raw = readPrimaryChatImageBytes(request);
            if (raw == null || raw.length == 0) {
                return ImageSemanticKind.UNKNOWN;
            }
            ImageSemanticKind k = classifyTextImageVsPortrait(raw);
            if (k != ImageSemanticKind.UNKNOWN) {
                log.info("【ETL】IMAGE 语义初判: {} | session={}", k, request.getSessionId());
            }
            return k;
        } catch (Exception e) {
            log.debug("【ETL】单图语义初判跳过: {}", e.toString());
            return ImageSemanticKind.UNKNOWN;
        }
    }

    private static boolean hasExplicitFaceAttachment(FraudRequest request) {
        if (request.getFaceImage() != null && !request.getFaceImage().isEmpty()) {
            return true;
        }
        if (request.getFaceFrames() != null) {
            for (MultipartFile f : request.getFaceFrames()) {
                if (f != null && !f.isEmpty()) {
                    return true;
                }
            }
        }
        if (request.getFaceImageBase64List() != null) {
            for (String s : request.getFaceImageBase64List()) {
                if (s != null && !s.isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static byte[] readPrimaryChatImageBytes(FraudRequest request) throws Exception {
        if (request.getImageData() != null && !request.getImageData().isEmpty()) {
            return AudioBase64Sanitizer.toCanonicalAudioFileBytes(request.getImageData().getBytes());
        }
        if (request.getImageBase64() != null && !request.getImageBase64().isBlank()) {
            byte[] dec = AudioBase64Sanitizer.parseAudioFieldToFileBytes(request.getImageBase64());
            if (dec != null && dec.length > 0) {
                return dec;
            }
        }
        return null;
    }

    /**
     * 轻量启发式：中心区域肤色占比 + 全图边缘密度，区分聊天/文档截图与人像照（无第三方模型依赖）。
     */
    private static ImageSemanticKind classifyTextImageVsPortrait(byte[] raw) {
        if (raw == null || raw.length < 32) {
            return ImageSemanticKind.UNKNOWN;
        }
        BufferedImage src;
        try {
            src = ImageIO.read(new ByteArrayInputStream(raw));
        } catch (Exception e) {
            return ImageSemanticKind.UNKNOWN;
        }
        if (src == null || src.getWidth() < 8 || src.getHeight() < 8) {
            return ImageSemanticKind.UNKNOWN;
        }
        BufferedImage img = scaleDownRgb(src, 160);
        int w = img.getWidth();
        int h = img.getHeight();
        int cx0 = Math.max(0, (int) (w * 0.22));
        int cx1 = Math.min(w, (int) (w * 0.78));
        int cy0 = Math.max(0, (int) (h * 0.18));
        int cy1 = Math.min(h, (int) (h * 0.88));
        int skin = 0;
        int cnt = 0;
        for (int y = cy0; y < cy1; y++) {
            for (int x = cx0; x < cx1; x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xff;
                int g = (rgb >> 8) & 0xff;
                int b = rgb & 0xff;
                cnt++;
                if (isSkinPixel(r, g, b)) {
                    skin++;
                }
            }
        }
        double skinFrac = cnt == 0 ? 0.0 : (double) skin / cnt;
        int edges = 0;
        int interior = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int gx = Math.abs(luma(img.getRGB(x + 1, y)) - luma(img.getRGB(x - 1, y)));
                int gy = Math.abs(luma(img.getRGB(x, y + 1)) - luma(img.getRGB(x, y - 1)));
                interior++;
                if (gx + gy > 95) {
                    edges++;
                }
            }
        }
        double edgeFrac = interior == 0 ? 0.0 : (double) edges / interior;
        if (skinFrac >= 0.26 && edgeFrac <= 0.52 && skinFrac >= edgeFrac * 0.32 + 0.08) {
            return ImageSemanticKind.PORTRAIT_LIKE;
        }
        if (skinFrac < 0.09 && edgeFrac >= 0.38) {
            return ImageSemanticKind.TEXT_LIKE;
        }
        if (edgeFrac >= 0.58 && skinFrac < 0.16) {
            return ImageSemanticKind.TEXT_LIKE;
        }
        return ImageSemanticKind.UNKNOWN;
    }

    private static BufferedImage scaleDownRgb(BufferedImage src, int maxSide) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        int max = Math.max(sw, sh);
        BufferedImage rgb = toIntRgb(src);
        if (max <= maxSide) {
            return rgb;
        }
        double scale = (double) maxSide / max;
        int nw = Math.max(1, (int) Math.round(sw * scale));
        int nh = Math.max(1, (int) Math.round(sh * scale));
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(rgb, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    private static BufferedImage toIntRgb(BufferedImage src) {
        if (src.getType() == BufferedImage.TYPE_INT_RGB) {
            return src;
        }
        BufferedImage rgb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return rgb;
    }

    private static int luma(int rgb) {
        int r = (rgb >> 16) & 0xff;
        int g = (rgb >> 8) & 0xff;
        int b = rgb & 0xff;
        return (299 * r + 587 * g + 114 * b) / 1000;
    }

    private static boolean isSkinPixel(int r, int g, int b) {
        return skinYCbCr(r, g, b)
                || (r > 95 && g > 40 && b > 20 && r > g && r > b && (r - g) > 15);
    }

    /** BT.601 近似，Cb/Cr 已加 128 偏移 */
    private static boolean skinYCbCr(int r, int g, int b) {
        int cb = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
        int cr = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
        return cr >= 130 && cr <= 188 && cb >= 77 && cb <= 140;
    }

    /**
     * 根据输入类型提取文本
     *
     * @param etlContext 非空；纯 AUDIO 等分支写 ASR「字幕表」侧车字段时需写入该上下文
     */
    private String extractText(FraudRequest request, ImageSemanticKind imageKind, ModelInputContext etlContext) throws Exception {
        String inputType = Optional.ofNullable(request.getInputType())
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toUpperCase(Locale.ROOT))
                .orElse("TEXT");

        // 纯文本情况
        if ("TEXT".equals(inputType)) {
            return Optional.ofNullable(request.getText()).orElse("");
        }

        if ("VIDEO".equals(inputType)) {
            if (!hasVideoPayload(request)) {
                return "[视频] 未检测到有效的视频文件，请上传 videoData 或 video_base64";
            }
            return "";
        }

        // 人像 / 深伪：不走 OCR；finalInputText 会作为大模型 user_input，须简短像「用户说的话」而非内部日志
        if (isPortraitDeepfakeInputType(request.getInputType())) {
            log.info("【ETL】人像/深伪模式（跳过 OCR）| Session: {} | inputType={}",
                    request.getSessionId(), request.getInputType());
            String userNote = Optional.ofNullable(request.getText()).map(String::trim).filter(s -> !s.isEmpty()).orElse("");
            String hint = "用户上传了人像类图片（本条无 OCR 正文）。请结合请求里附带的人脸图与人脸深伪检测字段，判断是否存在 AI 换脸、冒充或涉诈风险。";
            return userNote.isEmpty() ? hint : userNote + "\n\n" + hint;
        }

        // 单张 IMAGE 且初判为肖像：与 FACE_* 一致，跳过全文 OCR，由 handleMediaData 走深伪
        if ("IMAGE".equals(inputType) && imageKind == ImageSemanticKind.PORTRAIT_LIKE) {
            log.info("【ETL】IMAGE 初判为肖像类，跳过 OCR | Session: {}", request.getSessionId());
            String userNote = Optional.ofNullable(request.getText()).map(String::trim).filter(s -> !s.isEmpty()).orElse("");
            String hint = "用户上传了一张图片（系统判为肖像类，未做全文 OCR）。请结合图像与人脸/深伪检测字段，判断涉诈或合成脸风险。";
            return userNote.isEmpty() ? hint : userNote + "\n\n" + hint;
        }

        // 图片情况 -> 调用 OCR（multipart 或 JSON 内 image_base64）
        if ("IMAGE".equals(inputType)) {
            if (request.getImageData() != null && !request.getImageData().isEmpty()) {
                log.info("【ETL】检测到图片输入(multipart) | Session: {} | File: {}",
                        request.getSessionId(), request.getImageData().getOriginalFilename());
                return callRemoteService(request.getImageData(), ocrExtractPath());
            }
            byte[] imgBytes = AudioBase64Sanitizer.parseAudioFieldToFileBytes(request.getImageBase64());
            if (imgBytes != null && imgBytes.length > 0) {
                log.info("【ETL】检测到图片输入(base64) | Session: {} | bytes={}",
                        request.getSessionId(), imgBytes.length);
                return callRemoteServiceBytes(imgBytes, "image.png", ocrExtractPath());
            }
        }

        // 语音情况 -> 调用 ASR 转写（multipart 或 JSON 内 audio_base64，路径见 integrations.asr.recognize-path）
        if ("AUDIO".equals(inputType)) {
            if (request.getAudioData() != null && !request.getAudioData().isEmpty()) {
                log.info("【ETL】检测到语音输入(multipart) | Session: {} | File: {}",
                        request.getSessionId(), request.getAudioData().getOriginalFilename());
                byte[] audioBytes = AudioBase64Sanitizer.toCanonicalAudioFileBytes(request.getAudioData().getBytes());
                String name = request.getAudioData().getOriginalFilename();
                return callAsrForLlmWithOptionalSubtitleStorage(audioBytes,
                        name != null && !name.isBlank() ? name : "audio.bin", etlContext);
            }
            byte[] fromB64 = AudioBase64Sanitizer.parseAudioFieldToFileBytes(request.getAudioBase64());
            if (fromB64 != null && fromB64.length > 0) {
                log.info("【ETL】检测到语音输入(base64) | Session: {} | bytes={}",
                        request.getSessionId(), fromB64.length);
                return callAsrForLlmWithOptionalSubtitleStorage(fromB64, "audio.mp3", etlContext);
            }
        }

        log.warn("【ETL】未知的输入类型或文件为空: {}", inputType);
        return "";
    }

    /**
     * 处理媒体文件：转换为 Base64 存入上下文
     * ✅ 新增：集成 /deepfake/detect 深度伪造检测
     *
     * @param videoIngested 为 true 时主图已由视频关键帧写入 raw_image，此处不再用 request 主图覆盖（附带图 OCR 已在 processVideoIngest 处理）
     */
    private void handleMediaData(FraudRequest request, ModelInputContext context, boolean videoIngested,
                                 ImageSemanticKind imageKind) throws Exception {
        // 处理聊天/内容图片：纯 Base64（去 data URL / 误传 multipart 等），与音频一致
        byte[] chatImageBytes = null;
        if (!videoIngested) {
            chatImageBytes = readPrimaryChatImageBytes(request);
            if (chatImageBytes != null && chatImageBytes.length > 0) {
                context.setRawImageBase64(AudioBase64Sanitizer.encodeFileBytesToPureBase64(chatImageBytes));
            }
        }

        // 处理语音：统一为「仅音频文件」的纯 Base64，避免 multipart 原文被误编码进模型上下文
        byte[] audioFileBytes = null;
        if (request.getAudioData() != null && !request.getAudioData().isEmpty()) {
            audioFileBytes = AudioBase64Sanitizer.toCanonicalAudioFileBytes(request.getAudioData().getBytes());
        } else if (request.getAudioBase64() != null && !request.getAudioBase64().isBlank()) {
            audioFileBytes = AudioBase64Sanitizer.parseAudioFieldToFileBytes(request.getAudioBase64());
        }
        if (audioFileBytes != null && audioFileBytes.length > 0) {
            context.setRawAudioBase64(AudioBase64Sanitizer.encodeFileBytesToPureBase64(audioFileBytes));
        }

        // 人像 / 多帧深伪：faceImage + faceFrames + face_image_base64_list，或 FACE_* / IMAGE 初判肖像 下用主图（视频已做人像 DF 则跳过）
        if (!videoIngested) {
            List<byte[]> faceFrameBytes = collectFaceFrameBytes(request);
            if (faceFrameBytes.isEmpty() && isPortraitDeepfakeInputType(request.getInputType())
                    && chatImageBytes != null && chatImageBytes.length > 0) {
                faceFrameBytes = new ArrayList<>(List.of(chatImageBytes));
            }
            if (faceFrameBytes.isEmpty() && imageKind == ImageSemanticKind.PORTRAIT_LIKE
                    && chatImageBytes != null && chatImageBytes.length > 0) {
                faceFrameBytes = new ArrayList<>(List.of(chatImageBytes));
            }
            if (!faceFrameBytes.isEmpty()) {
                if (faceFrameBytes.size() == 1) {
                    applyFacePipelineToContext(faceFrameBytes.get(0), context);
                    context.setDeepfakeFrameCount(1);
                    context.setDeepfakeFlaggedFrames(Boolean.TRUE.equals(context.getDeepfakeResult()) ? 1 : 0);
                    context.setDeepfakeAggregateNote(null);
                } else {
                    applyMultiFrameDeepfakeToContext(faceFrameBytes, context);
                }
            }
        }
    }

    private static byte[] readAudioFileBytesFromRequest(FraudRequest request) throws Exception {
        if (request.getAudioData() != null && !request.getAudioData().isEmpty()) {
            return AudioBase64Sanitizer.toCanonicalAudioFileBytes(request.getAudioData().getBytes());
        }
        if (request.getAudioBase64() != null && !request.getAudioBase64().isBlank()) {
            return AudioBase64Sanitizer.parseAudioFieldToFileBytes(request.getAudioBase64());
        }
        return null;
    }

    private static boolean isRemoteExtractionNoise(String s) {
        if (s == null) {
            return true;
        }
        String t = s.trim();
        return t.isEmpty() || t.startsWith("[无法识别") || t.startsWith("[识别服务") || t.startsWith("[服务异常");
    }

    /**
     * 同一请求携带多模态时，将 {@link #extractText} 单分支未覆盖的配文、OCR、ASR 并入 {@code finalInputText}（视频已在 {@link #processVideoIngest} 内合并）。
     */
    private void augmentFinalInputWithParallelMedia(FraudRequest request, ModelInputContext context, boolean videoIngested) throws Exception {
        if (videoIngested || request == null || context == null) {
            return;
        }
        String it = Optional.ofNullable(request.getInputType()).map(s -> s.trim().toUpperCase(Locale.ROOT)).orElse("TEXT");
        String base = Optional.ofNullable(context.getFinalInputText()).orElse("").trim();

        String userNote = Optional.ofNullable(request.getText()).map(String::trim).filter(s -> !s.isEmpty()).orElse("");
        if (!userNote.isEmpty() && ("IMAGE".equals(it) || "AUDIO".equals(it)) && !base.startsWith(userNote)) {
            base = userNote + (base.isEmpty() ? "" : "\n\n") + base;
        }

        if ("TEXT".equals(it)) {
            if (context.getRawImageBase64() != null && !context.getRawImageBase64().isBlank()) {
                try {
                    byte[] img = Base64.getDecoder().decode(context.getRawImageBase64().trim());
                    if (img != null && img.length > 0) {
                        String ocr = callRemoteServiceBytes(img, "attachment.png", ocrExtractPath());
                        if (!isRemoteExtractionNoise(ocr)) {
                            base = base + (base.isEmpty() ? "" : "\n\n") + "【图片OCR】\n" + ocr.trim();
                        }
                    }
                } catch (IllegalArgumentException e) {
                    log.debug("【ETL】TEXT+图：raw_image Base64 解码跳过");
                }
            }
            byte[] audioB = readAudioFileBytesFromRequest(request);
            if (audioB != null && audioB.length > 0) {
                String asr = callAsrForLlmWithOptionalSubtitleStorage(audioB, "audio.mp3", context);
                if (!isRemoteExtractionNoise(asr)) {
                    base = base + (base.isEmpty() ? "" : "\n\n") + "【语音转写】\n" + asr.trim();
                }
            }
            context.setFinalInputText(base.trim());
            return;
        }

        if ("IMAGE".equals(it)) {
            byte[] audioB = readAudioFileBytesFromRequest(request);
            if (audioB != null && audioB.length > 0) {
                String asr = callAsrForLlmWithOptionalSubtitleStorage(audioB, "audio.mp3", context);
                if (!isRemoteExtractionNoise(asr)) {
                    base = base + (base.isEmpty() ? "" : "\n\n") + "【语音转写】\n" + asr.trim();
                }
            }
            context.setFinalInputText(base.trim());
            return;
        }

        if ("AUDIO".equals(it)) {
            byte[] img = readPrimaryChatImageBytes(request);
            if (img != null && img.length > 0) {
                String ocr = callRemoteServiceBytes(img, "image.png", ocrExtractPath());
                if (!isRemoteExtractionNoise(ocr)) {
                    base = "【图片OCR】\n" + ocr.trim() + (base.isEmpty() ? "" : "\n\n") + base;
                }
            }
            context.setFinalInputText(base.trim());
            return;
        }

        if (isPortraitDeepfakeInputType(request.getInputType())) {
            byte[] audioB = readAudioFileBytesFromRequest(request);
            if (audioB != null && audioB.length > 0) {
                String asr = callAsrForLlmWithOptionalSubtitleStorage(audioB, "audio.mp3", context);
                if (!isRemoteExtractionNoise(asr)) {
                    base = base + (base.isEmpty() ? "" : "\n\n") + "【语音转写】\n" + asr.trim();
                }
            }
        }

        context.setFinalInputText(base.trim());
    }

    /**
     * 单张「普通图片」上传：若 OCR 结果极少，推断更像人像图，自动补一次深伪检测（与显式 FACE_* 不重复）。
     */
    private void maybeAutoPortraitFromWeakImageOcr(FraudRequest request, ModelInputContext context, boolean videoIngested,
                                                   ImageSemanticKind imageKind) {
        if (videoIngested) {
            return;
        }
        if (imageKind == ImageSemanticKind.TEXT_LIKE || imageKind == ImageSemanticKind.PORTRAIT_LIKE) {
            return;
        }
        if (isPortraitDeepfakeInputType(request.getInputType())) {
            return;
        }
        String it = Optional.ofNullable(request.getInputType()).map(s -> s.trim().toUpperCase(Locale.ROOT)).orElse("");
        if (!"IMAGE".equals(it)) {
            return;
        }
        if (context.getRawImageBase64() == null || context.getRawImageBase64().isBlank()) {
            return;
        }
        if (context.getFaceImageBase64() != null && !context.getFaceImageBase64().isBlank()) {
            return;
        }
        String t = context.getFinalInputText();
        if (!isWeakOcrOrMinimalText(t)) {
            return;
        }
        try {
            byte[] img = Base64.getDecoder().decode(context.getRawImageBase64().trim());
            if (img.length == 0) {
                return;
            }
            applyFacePipelineToContext(img, context);
            String probe = "\n\n（图内可读文字很少，已补充人脸深伪检测；请结合人脸图与深伪字段判断。）";
            context.setFinalInputText((t == null ? "" : t.trim()) + probe);
        } catch (IllegalArgumentException e) {
            log.debug("自动人像深伪：raw_image Base64 解码失败");
        } catch (Exception e) {
            log.warn("自动人像深伪失败: {}", e.toString());
        }
    }

    private static boolean isWeakOcrOrMinimalText(String t) {
        if (t == null) {
            return true;
        }
        String s = t.trim();
        if (s.isEmpty()) {
            return true;
        }
        if (s.startsWith("[无法识别") || s.startsWith("[识别服务")) {
            return true;
        }
        return s.length() < 40;
    }

    /**
     * 收集前端提交的所有人像帧：单文件 faceImage、多文件 faceFrames、移动端 Base64 列表。
     */
    private List<byte[]> collectFaceFrameBytes(FraudRequest request) throws Exception {
        List<byte[]> out = new ArrayList<>();
        if (request.getFaceImage() != null && !request.getFaceImage().isEmpty()) {
            out.add(AudioBase64Sanitizer.toCanonicalAudioFileBytes(request.getFaceImage().getBytes()));
        }
        if (request.getFaceFrames() != null) {
            for (MultipartFile f : request.getFaceFrames()) {
                if (f != null && !f.isEmpty()) {
                    out.add(AudioBase64Sanitizer.toCanonicalAudioFileBytes(f.getBytes()));
                }
            }
        }
        if (request.getFaceImageBase64List() != null) {
            for (String b64 : request.getFaceImageBase64List()) {
                if (b64 == null || b64.isBlank()) {
                    continue;
                }
                byte[] dec = AudioBase64Sanitizer.parseAudioFieldToFileBytes(b64);
                if (dec != null && dec.length > 0) {
                    out.add(dec);
                }
            }
        }
        return out;
    }

    /**
     * 多帧：逐帧调用 /deepfake/detect，聚合策略——任一针为伪造则整体为真；置信度取各帧最大值；
     * 代表图取「置信度最高」的一帧编码为 {@link ModelInputContext#setFaceImageBase64} 供大模型人脸模态。
     */
    private void applyMultiFrameDeepfakeToContext(List<byte[]> frames, ModelInputContext context) {
        if (frames == null || frames.isEmpty()) {
            return;
        }
        String baseUrl = integrationsConfig.getDeepfake() == null ? null : integrationsConfig.getDeepfake().getBaseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            log.warn("【ETL】多帧深伪：base-url 未配置，跳过 DF，仅保留首帧为人脸图");
            byte[] first = frames.get(0);
            context.setFaceImageBase64(AudioBase64Sanitizer.encodeFileBytesToPureBase64(first));
            context.setDeepfakeResult(false);
            context.setDeepfakeConfidence(0.0);
            context.setDeepfakeFrameCount(frames.size());
            context.setDeepfakeFlaggedFrames(0);
            context.setDeepfakeAggregateNote(String.format(Locale.ROOT,
                    "多帧共 %d 帧：未配置 deepfake 服务地址，未执行远程度伪。", frames.size()));
            return;
        }

        int flagged = 0;
        double maxConf = -1.0;
        int bestIdx = 0;
        boolean anyFake = false;

        Map<String, Object> bestFrameMap = null;
        for (int i = 0; i < frames.size(); i++) {
            Map<String, Object> r = callDeepfakeService(frames.get(i));
            boolean df = coerceToBoolean(r.get("is_deepfake"), false);
            Double synth = getDoubleCaseInsensitive(r, "Deepfake", "deepfake");
            if (!df && synth != null && synth >= 0.5) {
                df = true;
            }
            double conf = synth != null ? synth : coerceToDouble(r.get("confidence"), 0.0);
            if (df) {
                flagged++;
                anyFake = true;
            }
            if (conf > maxConf) {
                maxConf = conf;
                bestIdx = i;
                bestFrameMap = r;
            }
        }
        if (maxConf < 0) {
            maxConf = 0.0;
        }

        byte[] best = frames.get(bestIdx);
        context.setFaceImageBase64(AudioBase64Sanitizer.encodeFileBytesToPureBase64(best));
        context.setDeepfakeResult(anyFake);
        context.setDeepfakeConfidence(maxConf);
        if (bestFrameMap != null) {
            Double realism = getDoubleCaseInsensitive(bestFrameMap, "Realism", "realism");
            Double synProb = getDoubleCaseInsensitive(bestFrameMap, "Deepfake", "deepfake");
            if (realism != null) {
                context.setDeepfakeRealism(realism);
            }
            if (synProb != null) {
                context.setDeepfakeSyntheticProb(synProb);
            }
        }
        context.setDeepfakeFrameCount(frames.size());
        context.setDeepfakeFlaggedFrames(flagged);
        String note = String.format(Locale.ROOT,
                "多帧深伪聚合：共 %d 帧，其中 %d 帧判定为伪造，各帧最高置信度为 %.4f；已选取置信度最高的一帧作为代表图送模态分析。",
                frames.size(), flagged, maxConf);
        context.setDeepfakeAggregateNote(note);
        log.info("【ETL】{}", note);
    }

    private void applyFacePipelineToContext(byte[] imageBytes, ModelInputContext context) {
        if (imageBytes == null || imageBytes.length == 0) {
            return;
        }
        try {
            String base64Image = AudioBase64Sanitizer.encodeFileBytesToPureBase64(imageBytes);
            context.setFaceImageBase64(base64Image);
            log.info("【ETL】人像图已写入 face_image_base64，长度: {}", base64Image.length());

            String baseUrl = integrationsConfig.getDeepfake() == null ? null : integrationsConfig.getDeepfake().getBaseUrl();
            if (baseUrl == null || baseUrl.isBlank()) {
                log.warn("【ETL】integrations.deepfake.base-url 未配置，跳过深伪 HTTP 调用");
                context.setDeepfakeResult(false);
                context.setDeepfakeConfidence(0.0);
                context.setDeepfakeRealism(null);
                context.setDeepfakeSyntheticProb(null);
                return;
            }

            Map<String, Object> detectionResult = callDeepfakeService(imageBytes);
            applyDeepfakeScoresToContext(detectionResult, context);
            log.info("【Deepfake 检测结果】伪造: {}, 置信度: {}, Realism: {}, Deepfake: {}",
                    context.getDeepfakeResult(),
                    context.getDeepfakeConfidence(),
                    context.getDeepfakeRealism(),
                    context.getDeepfakeSyntheticProb());
        } catch (Exception e) {
            log.error("【ETL】人像 / Deepfake 处理失败", e);
            context.setDeepfakeResult(false);
            context.setDeepfakeConfidence(0.0);
            context.setDeepfakeRealism(null);
            context.setDeepfakeSyntheticProb(null);
        }
    }

    /**
     * 兼容 Python 返回 {@code {Realism, Deepfake}} 与旧版 {@code is_deepfake}/{@code confidence}。
     */
    private void applyDeepfakeScoresToContext(Map<String, Object> detectionResult, ModelInputContext context) {
        if (detectionResult == null) {
            detectionResult = Map.of();
        }
        Double realism = getDoubleCaseInsensitive(detectionResult, "Realism", "realism");
        Double synth = getDoubleCaseInsensitive(detectionResult, "Deepfake", "deepfake");
        if (realism != null) {
            context.setDeepfakeRealism(realism);
        }
        if (synth != null) {
            context.setDeepfakeSyntheticProb(synth);
        }
        boolean legacyFake = coerceToBoolean(detectionResult.get("is_deepfake"), false);
        double legacyConf = coerceToDouble(detectionResult.get("confidence"), 0.0);
        if (synth != null) {
            context.setDeepfakeConfidence(synth);
            if (detectionResult.get("is_deepfake") == null) {
                context.setDeepfakeResult(synth >= 0.5);
            } else {
                context.setDeepfakeResult(legacyFake);
            }
        } else {
            context.setDeepfakeResult(legacyFake);
            context.setDeepfakeConfidence(legacyConf);
        }
    }

    private static Double getDoubleCaseInsensitive(Map<String, Object> m, String... candidateKeys) {
        if (m == null || m.isEmpty()) {
            return null;
        }
        outer:
        for (String wanted : candidateKeys) {
            for (Map.Entry<String, Object> e : m.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(wanted)) {
                    double v = coerceToDouble(e.getValue(), Double.NaN);
                    if (!Double.isNaN(v)) {
                        return v;
                    }
                    continue outer;
                }
            }
        }
        return null;
    }

    private static boolean mapLooksLikeDeepfakePayload(Map<String, Object> m) {
        if (m == null || m.isEmpty()) {
            return false;
        }
        for (String k : m.keySet()) {
            if (k == null) {
                continue;
            }
            String u = k.toLowerCase(Locale.ROOT);
            if ("is_deepfake".equals(u) || "confidence".equals(u) || "realism".equals(u) || "deepfake".equals(u)) {
                return true;
            }
        }
        return false;
    }

    private static boolean coerceToBoolean(Object v, boolean def) {
        if (v == null) {
            return def;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Number n) {
            return n.intValue() != 0;
        }
        if (v instanceof String s) {
            String t = s.trim().toLowerCase(Locale.ROOT);
            if ("true".equals(t) || "1".equals(t) || "yes".equals(t)) {
                return true;
            }
            if ("false".equals(t) || "0".equals(t) || "no".equals(t)) {
                return false;
            }
        }
        return def;
    }

    private static double coerceToDouble(Object v, double def) {
        if (v == null) {
            return def;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
                return def;
            }
        }
        return def;
    }

    /**
     * 通用远程调用：OCR（图片抽字）或 ASR 语音转写。
     */
    private String callRemoteService(MultipartFile file, String endpoint) throws Exception {
        byte[] fileBytes = AudioBase64Sanitizer.toCanonicalAudioFileBytes(file.getBytes());
        String name = file.getOriginalFilename();
        String fallback = isOcrExtractEndpoint(endpoint) ? "image.bin" : "audio.bin";
        return callRemoteServiceBytes(fileBytes, name != null && !name.isBlank() ? name : fallback, endpoint);
    }

    private String callRemoteServiceBytes(byte[] fileBytes, String originalFilename, String endpoint) {
        Map<String, Object> responseBody = fetchRemoteRecognitionMap(fileBytes, originalFilename, endpoint);
        if (responseBody == null) {
            return "";
        }
        return extractRecognitionText(responseBody, isAsrRecognizeEndpoint(endpoint));
    }

    /**
     * 调用 ASR 并解析「字幕表（仅落库）+ 说话人 1/2（进大模型）」三分路；若未同时命中两路说话人文本则回退为 {@link #extractRecognitionText}。
     */
    private String callAsrForLlmWithOptionalSubtitleStorage(byte[] fileBytes, String originalFilename, ModelInputContext context) {
        Map<String, Object> body = fetchRemoteRecognitionMap(fileBytes, originalFilename, asrRecognizePath());
        if (body == null) {
            return "";
        }
        Optional<DualSpeakerAsrPick> pick = tryPickDualSpeakerAsr(body, integrationsConfig.getAsr());
        if (pick.isPresent()) {
            DualSpeakerAsrPick p = pick.get();
            if (p.subtitleForStorage() != null && !p.subtitleForStorage().isBlank()) {
                appendAsrSubtitleToContext(context, p.subtitleForStorage());
            }
            return p.llmTranscript();
        }
        return extractRecognitionText(body, true);
    }

    private static void appendAsrSubtitleToContext(ModelInputContext context, String subtitlePiece) {
        if (context == null || subtitlePiece == null || subtitlePiece.isBlank()) {
            return;
        }
        String piece = subtitlePiece.trim();
        String cur = context.getAsrSubtitleForStorage();
        if (cur == null || cur.isBlank()) {
            context.setAsrSubtitleForStorage(piece);
        } else {
            context.setAsrSubtitleForStorage(cur.trim() + "\n\n---\n\n" + piece);
        }
    }

    private static final String DEFAULT_ASR_SUBTITLE_KEYS =
            "subtitle_table,subtitle_srt,subtitleTable,srt_subtitle,srt_text,字幕表,1";
    private static final String DEFAULT_ASR_SPK1_KEYS =
            "2,speaker_1,speaker1,spk_0,spk0_text,text_speaker_1,dialogue_speaker1,说话人1";
    private static final String DEFAULT_ASR_SPK2_KEYS =
            "3,speaker_2,speaker2,spk_1,spk1_text,text_speaker_2,dialogue_speaker2,说话人2";

    private record DualSpeakerAsrPick(String subtitleForStorage, String llmTranscript) {
    }

    private static Optional<DualSpeakerAsrPick> tryPickDualSpeakerAsr(Map<String, Object> body, IntegrationsConfig.Asr cfg) {
        List<String> kSub = splitIntegrationCsv(cfg != null ? cfg.getSubtitleStorageJsonKeys() : null, DEFAULT_ASR_SUBTITLE_KEYS);
        List<String> k1 = splitIntegrationCsv(cfg != null ? cfg.getSpeaker1LlmJsonKeys() : null, DEFAULT_ASR_SPK1_KEYS);
        List<String> k2 = splitIntegrationCsv(cfg != null ? cfg.getSpeaker2LlmJsonKeys() : null, DEFAULT_ASR_SPK2_KEYS);
        String s1 = findFirstMappedString(body, k1);
        String s2 = findFirstMappedString(body, k2);
        if (s1 == null || s1.isBlank() || s2 == null || s2.isBlank()) {
            return Optional.empty();
        }
        String subtitle = findFirstMappedString(body, kSub);
        String llm = "【说话人1】\n" + s1.trim() + "\n\n【说话人2】\n" + s2.trim();
        return Optional.of(new DualSpeakerAsrPick(subtitle, llm));
    }

    private static List<String> splitIntegrationCsv(String configured, String fallbackCsv) {
        String src = (configured == null || configured.isBlank()) ? fallbackCsv : configured;
        List<String> out = new ArrayList<>();
        for (String p : src.split(",")) {
            if (p == null) {
                continue;
            }
            String t = p.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out.isEmpty() ? List.of() : out;
    }

    /**
     * 在根 Map 及 {@code result}/{@code data}/{@code asr_result}/{@code payload} 子 Map 上，按候选键顺序取第一个非空字符串。
     */
    private static String findFirstMappedString(Map<String, Object> root, List<String> keyCandidates) {
        if (root == null || keyCandidates == null || keyCandidates.isEmpty()) {
            return null;
        }
        String hit = findFirstMappedStringInSingleMap(root, keyCandidates);
        if (hit != null) {
            return hit;
        }
        for (String nest : ASR_NESTED_MAP_KEYS) {
            Object n = root.get(nest);
            if (!(n instanceof Map<?, ?> raw)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> child = (Map<String, Object>) raw;
            hit = findFirstMappedStringInSingleMap(child, keyCandidates);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static String findFirstMappedStringInSingleMap(Map<String, Object> map, List<String> keyCandidates) {
        for (String k : keyCandidates) {
            String s = asNonBlankString(map.get(k));
            if (s != null) {
                return s;
            }
        }
        return null;
    }

    /**
     * OCR/ASR 远程调用的原始 JSON 体；HTTP 失败时返回 {@code null}（与空 body 区分交由 {@link #extractRecognitionText}）。
     */
    private Map<String, Object> fetchRemoteRecognitionMap(byte[] fileBytes, String originalFilename, String endpoint) {
        if (fileBytes == null || fileBytes.length == 0) {
            return null;
        }
        String fname = (originalFilename == null || originalFilename.isBlank()) ? "audio.bin" : originalFilename;
        String baseUrl = modelConfig.getService().getUrl();
        String fullUrl = UriComponentsBuilder
                .fromUriString(baseUrl)
                .path(endpoint)
                .build()
                .toUriString();

        log.debug("【ETL】调用远程服务: {}", fullUrl);

        try {
            ResponseEntity<Map<String, Object>> response;
            boolean jsonAsr = isAsrRecognizeEndpoint(endpoint)
                    && Optional.ofNullable(integrationsConfig.getAsr()).map(IntegrationsConfig.Asr::isUseJsonBody).orElse(false);
            boolean jsonOcr = isOcrExtractEndpoint(endpoint)
                    && Optional.ofNullable(integrationsConfig.getOcr()).map(IntegrationsConfig.Ocr::isUseJsonBody).orElse(true);
            if (jsonAsr) {
                response = exchangeAsrJson(fullUrl, fileBytes);
            } else if (jsonOcr) {
                response = exchangeOcrJson(fullUrl, fileBytes);
            } else {
                response = exchangeOcrOrAsrMultipart(fullUrl, fileBytes, fname, endpoint);
            }

            return response.getBody();

        } catch (HttpStatusCodeException e) {
            String snippet = "";
            try {
                String b = e.getResponseBodyAsString();
                if (b != null && !b.isBlank()) {
                    snippet = b.length() > 300 ? b.substring(0, 300) + "..." : b;
                }
            } catch (Exception ignored) {
                // ignore
            }
            log.warn("【ETL】远程服务 HTTP 错误 | endpoint={} | file={} | status={} | bodySnippet={}",
                    endpoint, fname, e.getStatusCode(), SensitiveDataMasker.preview(snippet, 300));
            return null;
        } catch (Exception e) {
            log.warn("【ETL】调用远程服务失败 | endpoint={} | file={} | {}", endpoint, fname, e.toString());
            return null;
        }
    }

    private void applyModelApiAuthHeaders(HttpHeaders headers) {
        if (modelConfig.getApi() == null) {
            return;
        }
        String key = modelConfig.getApi().getKey();
        if (key == null || key.isBlank()) {
            return;
        }
        headers.setBearerAuth(key);
        headers.set("X-API-KEY", key);
        headers.set("api-key", key);
    }

    private ResponseEntity<Map<String, Object>> exchangeAsrJson(String fullUrl, byte[] fileBytes) {
        Map<String, Object> json = new HashMap<>(2);
        json.put("audio_base64", Base64.getEncoder().encodeToString(fileBytes));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        applyModelApiAuthHeaders(headers);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(json, headers);
        return recognitionRestTemplate.exchange(
                fullUrl,
                HttpMethod.POST,
                entity,
                new ParameterizedTypeReference<Map<String, Object>>() {}
        );
    }

    /** 与 ASR 的 {@link #exchangeAsrJson} 对称：Python FastAPI 常见 {@code {"image_base64": "..."}} */
    private ResponseEntity<Map<String, Object>> exchangeOcrJson(String fullUrl, byte[] fileBytes) {
        Map<String, Object> json = new HashMap<>(2);
        json.put("image_base64", Base64.getEncoder().encodeToString(fileBytes));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        applyModelApiAuthHeaders(headers);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(json, headers);
        return recognitionRestTemplate.exchange(
                fullUrl,
                HttpMethod.POST,
                entity,
                new ParameterizedTypeReference<Map<String, Object>>() {}
        );
    }

    private ResponseEntity<Map<String, Object>> exchangeOcrOrAsrMultipart(
            String fullUrl, byte[] fileBytes, String fname, String endpoint) {
        String field = "file";
        if (isAsrRecognizeEndpoint(endpoint)) {
            String p = Optional.ofNullable(integrationsConfig.getAsr())
                    .map(IntegrationsConfig.Asr::getMultipartField)
                    .orElse(null);
            if (p != null && !p.isBlank()) {
                field = p.trim();
            }
        } else if (isOcrExtractEndpoint(endpoint)) {
            String p = Optional.ofNullable(integrationsConfig.getOcr())
                    .map(IntegrationsConfig.Ocr::getMultipartField)
                    .orElse(null);
            if (p != null && !p.isBlank()) {
                field = p.trim();
            }
        }
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add(field, new ByteArrayResource(fileBytes) {
            @Override
            public String getFilename() {
                return fname;
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        applyModelApiAuthHeaders(headers);
        HttpEntity<MultiValueMap<String, Object>> entity = new HttpEntity<>(body, headers);
        return recognitionRestTemplate.exchange(
                fullUrl,
                HttpMethod.POST,
                entity,
                new ParameterizedTypeReference<Map<String, Object>>() {}
        );
    }

    private static final String[] ASR_SEGMENT_KEYS = {
            "segments", "utterances", "sentences", "sentence_info",
            "chunks", "sentence_list", "shard"
    };

    private static final String[] ASR_NESTED_MAP_KEYS = {"result", "data", "asr_result", "payload"};

    /** OCR/通用识别：根上除 text 外常见的纯文本字段 */
    private static final String[] OCR_EXTRA_ROOT_STRING_KEYS = {
            "content", "message", "ocr_text", "ocrText", "extracted_text", "extractedText",
            "transcript", "raw_text", "body", "output", "answer", "recognition"
    };

    /** 常见包装层：其值可能是 String、Map（再含 text）或 List（行/框） */
    private static final String[] OCR_WRAPPER_KEYS = {
            "result", "data", "payload", "ocr_result", "response", "detail", "output", "info"
    };

    /**
     * 将 ASR JSON 转为「按时间先后」的说话人行文，避免仅 spk_0/spk_1 时两人各一大段难以对照。
     * 优先级：分段时间线列表 →（仅 ASR）分片宽松解析 → 纯文本 text → srt 字幕串 →
     * OCR 常见嵌套/result 字符串（仅 OCR）→ ASR 嵌套 transcript → 旧版 spk_0/spk_1 聚合。
     */
    private static String extractRecognitionText(Map<String, Object> responseBody, boolean speechToText) {
        if (responseBody == null) {
            return "[识别服务返回为空]";
        }
        boolean asr = speechToText;
        String fromSegments = tryFormatChronologicalSegments(responseBody);
        if (fromSegments != null) {
            return fromSegments;
        }
        // ASR：存在分片列表但标准解析失败时，先走宽松解析，避免误用根上整段「排版后」text（易把群昵称等统一成「闲话」）
        if (asr) {
            String lax = tryExtractAsrFromSegmentListsLax(responseBody);
            if (lax != null && !lax.isBlank()) {
                return lax;
            }
        }
        String text = asNonBlankString(responseBody.get("text"));
        if (text != null) {
            return text;
        }
        String srt = firstNonBlankString(responseBody, "srt", "subtitle", "subtitles");
        if (srt != null) {
            return srt;
        }
        if (!asr) {
            String ocr = tryExtractOcrOrWrappedPlainText(responseBody, 0);
            if (ocr != null) {
                return ocr;
            }
        } else {
            String nested = tryExtractAsrNestedTranscriptOnly(responseBody);
            if (nested != null) {
                return nested;
            }
            Object rootResult = responseBody.get("result");
            if (rootResult instanceof String s && asNonBlankString(s) != null) {
                return s.trim();
            }
        }
        return legacyAggregateSpeakers(responseBody);
    }

    /**
     * ASR 仅从 result/data 等 Map 子节点取 transcript，避免把 {@code result} 整段大字符串误当初级字段（与 OCR 分流）。
     */
    private static String tryExtractAsrNestedTranscriptOnly(Map<String, Object> root) {
        for (String nest : ASR_NESTED_MAP_KEYS) {
            Object n = root.get(nest);
            if (n instanceof Map<?, ?> raw) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) raw;
                String t = firstNonBlankString(child,
                        "text", "content", "transcript", "message", "recognition", "utterance");
                if (t != null) {
                    return t;
                }
            }
        }
        return null;
    }

    /**
     * 在根及嵌套 result/data 下查找第一段非空分片列表，尝试字符串行拼接或「发送者/对话内容」分列行。
     */
    private static String tryExtractAsrFromSegmentListsLax(Map<String, Object> root) {
        List<?> list = findFirstNonEmptySegmentList(root);
        if (list == null || list.isEmpty()) {
            return null;
        }
        String maps = formatSegmentList(list);
        if (maps != null && !maps.isBlank()) {
            return maps;
        }
        String strings = tryJoinStringOnlySegmentList(list);
        if (strings != null && !strings.isBlank()) {
            return strings;
        }
        return tryFormatColumnarDialogueSegments(list);
    }

    private static List<?> findFirstNonEmptySegmentList(Map<String, Object> root) {
        List<?> found = findSegmentListInMap(root);
        if (found != null && !found.isEmpty()) {
            return found;
        }
        for (String nest : ASR_NESTED_MAP_KEYS) {
            Object n = root.get(nest);
            if (n instanceof Map<?, ?> nm) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) nm;
                found = findSegmentListInMap(child);
                if (found != null && !found.isEmpty()) {
                    return found;
                }
            }
        }
        return null;
    }

    private static List<?> findSegmentListInMap(Map<String, Object> m) {
        for (String key : ASR_SEGMENT_KEYS) {
            Object v = m.get(key);
            if (v instanceof List<?> list && !list.isEmpty()) {
                return list;
            }
        }
        return null;
    }

    private static String tryJoinStringOnlySegmentList(List<?> list) {
        List<String> parts = new ArrayList<>();
        for (Object el : list) {
            if (el instanceof String s) {
                String t = asNonBlankString(s);
                if (t != null) {
                    parts.add(t);
                }
            } else {
                return null;
            }
        }
        return parts.isEmpty() ? null : String.join("\n", parts);
    }

    /**
     * 兼容「发送者ID / 对话内容」分列的 ASR 行表（常见于从 IM 导出的识别结果）。
     */
    private static String tryFormatColumnarDialogueSegments(List<?> list) {
        List<String> lines = new ArrayList<>();
        boolean anyDialogKey = false;
        for (Object el : list) {
            if (!(el instanceof Map<?, ?> raw)) {
                return null;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> row = (Map<String, Object>) raw;
            if (row.containsKey("对话内容") || row.containsKey("发送者ID") || row.containsKey("发送者")) {
                anyDialogKey = true;
            }
            String sender = firstNonBlankString(row,
                    "发送者ID", "发送者", "sender_id", "senderId", "sender", "speaker_name", "speakerName",
                    "nickname", "nick", "role", "role_name", "name", "spk_name", "说话人", "发言人");
            String body = firstNonBlankString(row,
                    "对话内容", "text", "content", "transcript", "sentence", "msg", "asr_text", "value", "word", "dst");
            if (body == null) {
                continue;
            }
            if (sender != null) {
                lines.add("发送者ID：" + sender + "\n对话内容：" + body);
            } else {
                lines.add(body);
            }
        }
        if (lines.isEmpty() || !anyDialogKey) {
            return null;
        }
        return String.join("\n\n", lines);
    }

    /**
     * 解析 OCR 常见返回：如 {@code {"code":200,"result":"全文..."}} 或 {@code data: { text: "..." }}，
     * 避免误落入仅适配 ASR 的 {@link #legacyAggregateSpeakers} 而产生 {@code [无法识别内容]}。
     */
    private static String tryExtractOcrOrWrappedPlainText(Map<String, Object> m, int depth) {
        if (m == null || depth > 10) {
            return null;
        }
        String flat = firstNonBlankString(m, OCR_EXTRA_ROOT_STRING_KEYS);
        if (flat != null) {
            return flat;
        }
        for (String wrap : OCR_WRAPPER_KEYS) {
            Object v = m.get(wrap);
            if (v == null) {
                continue;
            }
            if (v instanceof String s) {
                String t = asNonBlankString(s);
                if (t != null) {
                    return t;
                }
                continue;
            }
            if (v instanceof Map<?, ?> rawChild) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) rawChild;
                String inner = firstNonBlankString(child,
                        "text", "content", "message", "ocr_text", "ocrText", "extracted_text", "transcript");
                if (inner != null) {
                    return inner;
                }
                String deep = tryExtractOcrOrWrappedPlainText(child, depth + 1);
                if (deep != null) {
                    return deep;
                }
            }
            if (v instanceof List<?> list) {
                String joined = tryJoinOcrLineList(list);
                if (joined != null) {
                    return joined;
                }
            }
        }
        return null;
    }

    /**
     * 行级 OCR：{@code [{"text":"..."}]} 或纯字符串列表。
     */
    private static String tryJoinOcrLineList(List<?> list) {
        if (list == null || list.isEmpty()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (Object el : list) {
            if (el instanceof String s) {
                String t = asNonBlankString(s);
                if (t != null) {
                    parts.add(t);
                }
            } else if (el instanceof Map<?, ?> rm) {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) rm;
                String line = firstNonBlankString(row,
                        "text", "content", "word", "line", "transcript", "value", "msg");
                if (line != null) {
                    parts.add(line);
                }
            }
        }
        if (parts.isEmpty()) {
            return null;
        }
        return String.join("\n", parts);
    }

    /**
     * 从根对象及常见嵌套 map 中查找分片列表并格式化为按时间排序的「说话人N: …」多行文本。
     */
    private static String tryFormatChronologicalSegments(Map<String, Object> root) {
        String s = formatSegmentsFromMap(root);
        if (s != null) {
            return s;
        }
        for (String nest : ASR_NESTED_MAP_KEYS) {
            Object n = root.get(nest);
            if (n instanceof Map<?, ?> nm) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) nm;
                s = formatSegmentsFromMap(child);
                if (s != null) {
                    return s;
                }
            }
        }
        return null;
    }

    private static String formatSegmentsFromMap(Map<String, Object> m) {
        for (String key : ASR_SEGMENT_KEYS) {
            String s = formatSegmentList(m.get(key));
            if (s != null) {
                return s;
            }
        }
        return null;
    }

    /**
     * @return 非空多行文本，或无法解析时 null
     */
    /**
     * 数值说话人 ID 缺失时，部分 ASR/IM 导出会把群昵称（如「闲话」）误标到每一句；多人对话时改为按句交替「说话人1/2」。
     * 集合内存小写键，匹配时用 {@link String#toLowerCase(Locale)}。
     */
    private static final Set<String> WEAK_DIARIZATION_LABELS;

    static {
        String[] raw = {
                "闲话", "未知", "默认", "用户", "好友", "群成员", "对方", "我", "他", "她", "匿名", "member", "unknown"
        };
        Set<String> s = new HashSet<>();
        for (String x : raw) {
            s.add(x.toLowerCase(Locale.ROOT));
        }
        WEAK_DIARIZATION_LABELS = Collections.unmodifiableSet(s);
    }

    @SuppressWarnings("unchecked")
    private static String formatSegmentList(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        List<AsrTimedLine> lines = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Object el = list.get(i);
            if (!(el instanceof Map)) {
                continue;
            }
            Map<String, Object> seg = (Map<String, Object>) el;
            String tx = extractSegmentText(seg);
            if (tx == null || tx.isBlank()) {
                continue;
            }
            Double start = extractSegmentStartSeconds(seg);
            String label = resolveSegmentSpeakerDisplayLabel(seg);
            lines.add(new AsrTimedLine(start, i, label, tx.trim()));
        }
        if (lines.isEmpty()) {
            return null;
        }
        boolean anyStart = lines.stream().anyMatch(l -> l.startSec != null);
        lines.sort(Comparator
                .comparing((AsrTimedLine l) -> anyStart && l.startSec != null ? l.startSec : Double.POSITIVE_INFINITY)
                .thenComparingInt(l -> l.listOrder));
        // 排序后再纠偏弱昵称：按时间线交替说话人，避免群名「闲话」被误标到每一句
        normalizeWeakUniformSpeakerLabels(lines);
        StringBuilder sb = new StringBuilder();
        for (AsrTimedLine l : lines) {
            sb.append(l.speakerLabel).append(": ").append(l.text).append('\n');
        }
        return sb.toString().trim();
    }

    /**
     * 优先用数值 spk/speaker 生成「说话人N」；否则再用昵称类字段，避免无 spk 时全部落成同一弱昵称。
     */
    private static String resolveSegmentSpeakerDisplayLabel(Map<String, Object> seg) {
        Object numish = firstPresent(seg, "spk", "speaker", "speaker_id", "channel", "spk_id", "spk_idx");
        if (numish instanceof Number n) {
            return "说话人" + (Math.max(0, n.intValue()) + 1);
        }
        if (numish instanceof String s) {
            String t = s.trim();
            Matcher m = Pattern.compile("(\\d+)\\s*$").matcher(t);
            if (m.find()) {
                return "说话人" + (Math.max(0, Integer.parseInt(m.group(1))) + 1);
            }
            if ("SPEAKER_00".equalsIgnoreCase(t) || "SPK0".equalsIgnoreCase(t)) {
                return "说话人1";
            }
            if ("SPEAKER_01".equalsIgnoreCase(t) || "SPK1".equalsIgnoreCase(t)) {
                return "说话人2";
            }
        }
        String named = firstNonBlankString(seg,
                "speaker_name", "speakerName", "sender_name", "senderName", "发送者", "发送者ID",
                "nickname", "nick", "role", "role_name", "name", "spk_name", "说话人", "发言人");
        if (named != null) {
            return named;
        }
        if (numish instanceof String s && !s.isBlank()) {
            return s.trim();
        }
        return "说话人" + (extractSpeakerIndex(seg) + 1);
    }

    private static void normalizeWeakUniformSpeakerLabels(List<AsrTimedLine> lines) {
        if (lines.size() < 2) {
            return;
        }
        String first = lines.get(0).speakerLabel;
        if (first == null || first.isBlank()) {
            return;
        }
        boolean allSame = lines.stream().allMatch(l -> first.trim().equalsIgnoreCase(
                l.speakerLabel == null ? "" : l.speakerLabel.trim()));
        if (!allSame) {
            return;
        }
        if (!WEAK_DIARIZATION_LABELS.contains(first.trim().toLowerCase(Locale.ROOT))) {
            return;
        }
        for (int i = 0; i < lines.size(); i++) {
            AsrTimedLine old = lines.get(i);
            String alt = "说话人" + ((i % 2) + 1);
            lines.set(i, new AsrTimedLine(old.startSec, old.listOrder, alt, old.text));
        }
    }

    private static String extractSegmentText(Map<String, Object> seg) {
        Object v = firstPresent(seg,
                "对话内容", "text", "transcript", "sentence", "content", "msg", "asr_text", "value",
                "word", "dst", "target", "one_best", "utterance");
        return v == null ? null : String.valueOf(v);
    }

    private static Double extractSegmentStartSeconds(Map<String, Object> seg) {
        Object v = firstPresent(seg, "start", "start_time", "begin", "begin_time", "offset", "t_begin", "from");
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            double d = n.doubleValue();
            // 常见毫秒时间轴：大于 300 且无小数时按毫秒理解
            if (d > 300.0 && Math.abs(d - Math.rint(d)) < 1e-6) {
                return d / 1000.0;
            }
            return d;
        }
        if (v instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Number) {
            return ((Number) list.get(0)).doubleValue() / 1000.0;
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                double d = Double.parseDouble(s.trim());
                if (d > 300.0 && Math.abs(d - Math.rint(d)) < 1e-6) {
                    return d / 1000.0;
                }
                return d;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static int extractSpeakerIndex(Map<String, Object> seg) {
        Object v = firstPresent(seg, "spk", "speaker", "speaker_id", "channel", "spk_id", "spk_idx");
        if (v instanceof Number n) {
            return Math.max(0, n.intValue());
        }
        if (v instanceof String s) {
            String t = s.trim();
            Matcher m = Pattern.compile("(\\d+)\\s*$").matcher(t);
            if (m.find()) {
                return Math.max(0, Integer.parseInt(m.group(1)));
            }
            if ("SPEAKER_00".equalsIgnoreCase(t) || "SPK0".equalsIgnoreCase(t)) {
                return 0;
            }
            if ("SPEAKER_01".equalsIgnoreCase(t) || "SPK1".equalsIgnoreCase(t)) {
                return 1;
            }
        }
        return 0;
    }

    private static Object firstPresent(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            if (m.containsKey(k) && m.get(k) != null) {
                return m.get(k);
            }
        }
        return null;
    }

    private static String asNonBlankString(Object o) {
        if (o == null) {
            return null;
        }
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }

    private static String firstNonBlankString(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            String s = asNonBlankString(m.get(k));
            if (s != null) {
                return s;
            }
        }
        return null;
    }

    /** 旧版：整段按人聚合；仅当上游无时间线字段时使用。 */
    private static String legacyAggregateSpeakers(Map<String, Object> responseBody) {
        StringBuilder sb = new StringBuilder();
        String spk0 = asNonBlankString(responseBody.get("spk_0"));
        if (spk0 != null) {
            sb.append("说话人1: ").append(spk0).append('\n');
        }
        String spk1 = asNonBlankString(responseBody.get("spk_1"));
        if (spk1 != null) {
            sb.append("说话人2: ").append(spk1).append('\n');
        }
        if (sb.length() > 0) {
            log.warn("【ETL】ASR 仅返回 spk_0/spk_1 聚合，无法按真实时间交错；请上游返回 segments/utterances 或 srt");
            return sb.toString().trim();
        }
        return "[无法识别内容]";
    }

    private static final class AsrTimedLine {
        final Double startSec;
        final int listOrder;
        final String speakerLabel;
        final String text;

        AsrTimedLine(Double startSec, int listOrder, String speakerLabel, String text) {
            this.startSec = startSec;
            this.listOrder = listOrder;
            this.speakerLabel = speakerLabel == null || speakerLabel.isBlank() ? "说话人1" : speakerLabel;
            this.text = text;
        }
    }

    /**
     * 调用 /deepfake/detect：默认 JSON，体为远端 {@code DeepFakeRequest} 即仅 {@code image_base64}；携带 {@code model.api.key}。
     */
    private Map<String, Object> callDeepfakeService(byte[] imageBytes) {
        IntegrationsConfig.Deepfake cfg = integrationsConfig.getDeepfake();
        String baseUrl = cfg == null ? null : cfg.getBaseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            log.warn("【ETL】Deepfake base-url 未配置，跳过远程调用");
            return Map.of("is_deepfake", false, "confidence", 0.0, "error", "deepfake base-url not configured");
        }
        try {
            if (cfg.isUseJsonBody()) {
                return deepfakeExchangeJson(trimTrailingSlash(baseUrl), imageBytes);
            }
            return deepfakeExchangeMultipart(trimTrailingSlash(baseUrl), imageBytes);
        } catch (HttpStatusCodeException e) {
            return deepfakeFailureMap(e);
        } catch (Exception e) {
            log.warn("【ETL】调用 Deepfake 服务异常: {}", e.toString());
            return Map.of("is_deepfake", false, "confidence", 0.0, "error", e.getMessage());
        }
    }

    private static String trimTrailingSlash(String baseUrl) {
        String s = baseUrl.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private Map<String, Object> deepfakeExchangeJson(String baseUrl, byte[] imageBytes) {
        String url = baseUrl + "/deepfake/detect";
        log.debug("【ETL】调用 Deepfake 服务(JSON): {}", url);
        // 与 Python DeepFakeRequest(BaseModel): image_base64: str 严格一致，仅单字段
        Map<String, Object> jsonBody = Map.of("image_base64", Base64.getEncoder().encodeToString(imageBytes));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        applyModelApiAuthHeaders(headers);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(jsonBody, headers);
        ResponseEntity<Map<String, Object>> response = deepfakeRestTemplate.exchange(
                url,
                HttpMethod.POST,
                entity,
                new ParameterizedTypeReference<Map<String, Object>>() {}
        );
        return mapDeepfakeFromResponse(response);
    }

    private Map<String, Object> deepfakeExchangeMultipart(String baseUrl, byte[] imageBytes) throws HttpStatusCodeException {
        String url = baseUrl + "/deepfake/detect";
        IntegrationsConfig.Deepfake df = integrationsConfig.getDeepfake();
        String partName = (df == null || df.getMultipartField() == null || df.getMultipartField().isBlank())
                ? "file"
                : df.getMultipartField().trim();
        log.debug("【ETL】调用 Deepfake 服务(multipart): {} | part={}", url, partName);

        // 勿手动设置外层 multipart/form-data（无 boundary 时易触发对端解析/校验异常）；
        // 使用 MultipartBodyBuilder 由 Spring 生成带 boundary 的 Content-Type。
        ByteArrayResource imageResource = new ByteArrayResource(imageBytes) {
            @Override
            public String getFilename() {
                return "face_image.jpg";
            }
        };
        MultipartBodyBuilder mb = new MultipartBodyBuilder();
        mb.part(partName, imageResource).contentType(MediaType.IMAGE_JPEG);

        HttpHeaders headers = new HttpHeaders();
        applyModelApiAuthHeaders(headers);

        MultiValueMap<String, HttpEntity<?>> multipartBody = mb.build();
        HttpEntity<MultiValueMap<String, HttpEntity<?>>> entity = new HttpEntity<>(multipartBody, headers);

        ResponseEntity<Map<String, Object>> response = deepfakeRestTemplate.exchange(
                url,
                HttpMethod.POST,
                entity,
                new ParameterizedTypeReference<Map<String, Object>>() {}
        );
        return mapDeepfakeFromResponse(response);
    }

    private static Map<String, Object> mapDeepfakeFromResponse(ResponseEntity<Map<String, Object>> response) {
        if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
            return normalizeDeepfakeResponseMap(response.getBody());
        }
        log.warn("【ETL】Deepfake 服务返回非成功状态: {}", response.getStatusCode());
        return Map.of("is_deepfake", false, "confidence", 0.0, "error", "Service returned " + response.getStatusCode());
    }

    /**
     * 兼容 {@code {is_deepfake, confidence}} 与 {@code {code, result:{...}}} 等嵌套。
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> normalizeDeepfakeResponseMap(Map<String, Object> body) {
        if (body == null) {
            return Map.of("is_deepfake", false, "confidence", 0.0, "error", "empty body");
        }
        if (mapLooksLikeDeepfakePayload(body)) {
            return body;
        }
        for (String key : new String[] {"data", "result", "payload"}) {
            Object v = body.get(key);
            if (v instanceof Map<?, ?> m) {
                Map<String, Object> inner = (Map<String, Object>) m;
                if (mapLooksLikeDeepfakePayload(inner)) {
                    return inner;
                }
            }
        }
        return body;
    }

    private static Map<String, Object> deepfakeFailureMap(HttpStatusCodeException e) {
        String snippet = "";
        try {
            String b = e.getResponseBodyAsString();
            if (b != null && !b.isBlank()) {
                snippet = b.length() > 400 ? b.substring(0, 400) + "..." : b;
            }
        } catch (Exception ignored) {
            // ignore
        }
        log.warn("【ETL】Deepfake 服务 HTTP {} | bodySnippet={}", e.getStatusCode(), SensitiveDataMasker.preview(snippet, 400));
        return Map.of("is_deepfake", false, "confidence", 0.0, "error", "HTTP " + e.getRawStatusCode());
    }
}
