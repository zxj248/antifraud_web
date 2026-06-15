package org.myitcode.antifraud_web.controller;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.myitcode.antifraud_web.dto.req.FraudRequest;
import org.myitcode.antifraud_web.dto.resp.FraudResponse;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.service.api.AntiFraudService;
import org.myitcode.antifraud_web.service.api.AuthService;
import org.myitcode.antifraud_web.repository.UserRepository;
import org.myitcode.antifraud_web.util.QRCodeUtil;
import org.myitcode.antifraud_web.util.SensitiveDataMasker;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.beans.factory.annotation.Value;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Supplier;

/**
 * 【控制层】反诈分析接口
 * 【增强版】集成了 Deepfake 检测参数传递与二维码增强逻辑
 * <p>与前端约定的字段说明、安全报告与监护人通报示例见 {@code docs/frontend-api-contract.md}。
 */
@Slf4j
@RestController
@RequestMapping("/api/antifraud")
@RequiredArgsConstructor
public class FraudController {

    private final AntiFraudService antiFraudService;
    private final MeterRegistry meterRegistry;
    private final AuthService authService;
    private final UserRepository userRepository;
    private final AntifraudConfig antifraudConfig;

    @Value("${spring.application.version:1.0.0}")
    private String appVersion;

    // ======================[ 核心改动：通用业务执行模板 ]=======================
    private <T> ResponseEntity<Result<T>> executeBusiness(String endpoint, Supplier<T> businessLogic) {
        List<Tag> tags = new ArrayList<>();
        tags.add(Tag.of("endpoint", endpoint));
        try {
            T result = businessLogic.get();
            tags.add(Tag.of("status", "success"));
            meterRegistry.counter("antifraud.api.requests.total", tags).increment();

            if (result instanceof FraudResponse response) {
                String riskLevel = Optional.ofNullable(response.getRiskLevel()).orElse("UNKNOWN");
                meterRegistry.counter("antifraud.api.risk.distribution", "level", riskLevel).increment();
                if (response.getDynamicRiskScore() >= antifraudConfig.getScoring().getHighRiskThreshold()) {
                    meterRegistry.counter("antifraud.api.risk.critical").increment();
                }
            }
            return ResponseEntity.ok(Result.success(result));
        } catch (BusinessException e) {
            log.warn("【业务异常】{} | Code: {} | Message: {}", endpoint, e.getCode(), e.getMessage());
            tags.add(Tag.of("status", "business_error"));
            tags.add(Tag.of("error_code", String.valueOf(e.getCode())));
            meterRegistry.counter("antifraud.api.requests.error", tags).increment();
            return ResponseEntity.status(toHttpStatus(e.getCode())).body(Result.error(e.getCode(), e.getMessage()));
        } catch (Exception e) {
            log.error("【系统异常】{} 接口发生严重异常", endpoint, e);
            tags.add(Tag.of("status", "system_error"));
            meterRegistry.counter("antifraud.api.requests.error", tags).increment();
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Result.error(500, "系统繁忙，请稍后重试"));
        }
    }

    // ======================[ 接口实现 ]=======================
    @GetMapping("/info")
    public Result<Map<String, Object>> getInfo() {
        Map<String, Object> info = new HashMap<>();
        info.put("service_name", "Antifraud-Backend-A");
        info.put("version", appVersion);
        info.put("timestamp", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        info.put("status", "RUNNING");
        info.put("config.high_risk_threshold", antifraudConfig.getScoring().getHighRiskThreshold());
        var uptimeGauge = meterRegistry.find("process.uptime").gauge();
        if (uptimeGauge != null) {
            info.put("uptime_seconds", uptimeGauge.value());
        } else {
            info.put("uptime_seconds", "N/A (Metric not found)");
        }
        log.info("【API 查询】系统信息被查询");
        return Result.success(info);
    }

    /**
     * 【核心增强】Web 端分析接口
     * 1. 解析 Token 获取 userId
     * 2. 处理二维码图片
     * 3. 传递 Deepfake 检测参数 (由前端或 Nginx 透传)
     */
    @PostMapping("/analyze")
    public ResponseEntity<Result<FraudResponse>> analyze(
            @Valid @ModelAttribute FraudRequest request,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "videoData", required = false) MultipartFile videoFile,
            @RequestParam(value = "video", required = false) MultipartFile videoAlt,
            @RequestParam(value = "imageData", required = false) MultipartFile imageFile,
            @RequestParam(value = "image", required = false) MultipartFile imageAlt,
            @RequestParam(value = "file", required = false) MultipartFile imageGenericFile,
            @RequestParam(value = "video_base64", required = false) String videoBase64Form,
            @RequestParam(value = "videoBase64", required = false) String videoBase64CamelForm,
            @RequestParam(value = "image_base64", required = false) String imageBase64Form,
            @RequestParam(value = "imageBase64", required = false) String imageBase64CamelForm,
            @RequestParam(value = "faceImage", required = false) MultipartFile faceImageParam,
            @RequestParam(value = "face_image", required = false) MultipartFile faceImageSnake,
            @RequestParam(value = "faceFrames", required = false) MultipartFile[] faceFramesParam,
            @RequestParam(value = "audio_base64", required = false) String audioBase64Form,
            @RequestParam(value = "audioBase64", required = false) String audioBase64CamelForm) {

        if (request == null) {
            throw new BusinessException(400, "请求参数不能为空");
        }
        bindUserFromOptionalToken(request, authHeader);

        // --- 2. 多模态预处理 (二维码) ---
        MultipartFile resolvedVideo = firstNonEmptyMultipart(videoFile, videoAlt, request.getVideoData());
        if (resolvedVideo != null && !resolvedVideo.isEmpty()) {
            request.setVideoData(resolvedVideo);
            if (request.getInputType() == null || request.getInputType().isBlank()) {
                request.setInputType("VIDEO");
            }
        }
        String vidB64 = firstNonBlank(videoBase64Form, videoBase64CamelForm);
        if (vidB64 != null && (request.getVideoBase64() == null || request.getVideoBase64().isBlank())) {
            request.setVideoBase64(vidB64);
        }
        if ((request.getVideoData() != null && !request.getVideoData().isEmpty()
                || (request.getVideoBase64() != null && !request.getVideoBase64().isBlank()))
                && (request.getInputType() == null || request.getInputType().isBlank())) {
            request.setInputType("VIDEO");
        }
        // 图片：与音频一致，支持 multipart 多字段名 + 表单纯 Base64（对齐移动端 JSON 的 image_base64）
        MultipartFile resolvedImage = firstNonEmptyMultipart(imageFile, imageAlt, imageGenericFile, request.getImageData());
        if (resolvedImage != null && !resolvedImage.isEmpty()) {
            request.setImageData(resolvedImage);
            if (request.getInputType() == null || request.getInputType().isBlank()) {
                request.setInputType("IMAGE");
            }
            preprocessQRCode(request, resolvedImage);
        }
        MultipartFile resolvedFace = firstNonEmptyMultipart(faceImageParam, faceImageSnake, request.getFaceImage());
        if (resolvedFace != null && !resolvedFace.isEmpty()) {
            request.setFaceImage(resolvedFace);
            if ((request.getInputType() == null || request.getInputType().isBlank())
                    && (resolvedImage == null || resolvedImage.isEmpty())) {
                request.setInputType("FACE_IMAGE");
            }
        }
        if (faceFramesParam != null) {
            if (request.getFaceFrames() == null) {
                request.setFaceFrames(new ArrayList<>());
            }
            for (MultipartFile f : faceFramesParam) {
                if (f != null && !f.isEmpty()) {
                    request.getFaceFrames().add(f);
                }
            }
        }
        boolean anyFaceFrames = request.getFaceFrames() != null
                && request.getFaceFrames().stream().anyMatch(f -> f != null && !f.isEmpty());
        if (anyFaceFrames && (request.getInputType() == null || request.getInputType().isBlank())
                && (resolvedImage == null || resolvedImage.isEmpty())
                && (resolvedFace == null || resolvedFace.isEmpty())) {
            request.setInputType("FACE_IMAGE");
        }
        String imgB64 = firstNonBlank(imageBase64Form, imageBase64CamelForm);
        if (imgB64 != null && (request.getImageBase64() == null || request.getImageBase64().isBlank())) {
            request.setImageBase64(imgB64);
        }
        String audB64 = firstNonBlank(audioBase64Form, audioBase64CamelForm);
        if (audB64 != null && (request.getAudioBase64() == null || request.getAudioBase64().isBlank())) {
            request.setAudioBase64(audB64);
        }
        validateBoundMediaFields(request);

        // --- 3. 日志与监控 ---
        // ✅ 这里会打印出 FraudRequest 中包含的 deepfakeResult 等字段
        log.info("【Web-分析】请求参数 | User: {} | Session: {} | HasVideo: {} | HasImage: {} | DeepfakeResult: {}",
                request.getUserId(),
                request.getSessionId(),
                (resolvedVideo != null && !resolvedVideo.isEmpty())
                        || (request.getVideoBase64() != null && !request.getVideoBase64().isBlank()),
                (resolvedImage != null && !resolvedImage.isEmpty())
                        || (request.getImageBase64() != null && !request.getImageBase64().isBlank()),
                request.getDeepfakeResult()); // 假设 FraudRequest 已添加该 getter

        // --- 4. 业务执行 ---
        long analyzeStartMs = System.currentTimeMillis();
        return executeBusiness("web_analyze", () -> {
            FraudResponse response = antiFraudService.analyzeRisk(request);
            long elapsedMs = System.currentTimeMillis() - analyzeStartMs;
            logWebResponse(request, response, elapsedMs);
            return response;
        });
    }

    @PostMapping({"/mobile/analyze", "/analyze/mobile"})
    public ResponseEntity<Result<FraudResponse>> analyzeFromMobile(
            @Valid @RequestBody FraudRequest request,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        if (request == null) {
            throw new BusinessException(400, "请求体不能为空");
        }
        bindUserFromOptionalToken(request, authHeader);
        String deviceId = Optional.ofNullable(request.getDeviceId()).orElse("UnknownDevice");
        String sessionId = Optional.ofNullable(request.getSessionId())
                .filter(id -> !id.trim().isEmpty())
                .orElse("mobile_session_" + deviceId);
        request.setSessionId(sessionId);
        validateBoundMediaFields(request);

        log.info("【API 接收-Mobile】| 设备: {} | 会话: {} | 来源: {} | Deepfake: {}",
                deviceId, sessionId,
                SensitiveDataMasker.preview(Optional.ofNullable(request.getSourceType()).orElse("UNKNOWN"), 80),
                request.getDeepfakeResult());

        return executeBusiness("mobile_analyze", () -> {
            FraudResponse response = antiFraudService.analyzeRisk(request);
            logMobileResponse(deviceId, response);
            return response;
        });
    }

    // ======================[ 辅助方法 ]=======================
    private static MultipartFile firstNonEmptyMultipart(MultipartFile... files) {
        if (files == null) {
            return null;
        }
        for (MultipartFile f : files) {
            if (f != null && !f.isEmpty()) {
                return f;
            }
        }
        return null;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        if (b != null && !b.isBlank()) {
            return b;
        }
        return null;
    }

    private static void validateBoundMediaFields(FraudRequest request) {
        ensureMaxLength("text", request.getText(), FraudRequest.MAX_TEXT_CHARS);
        ensureMaxLength("audio_base64", request.getAudioBase64(), FraudRequest.MAX_AUDIO_BASE64_CHARS);
        ensureMaxLength("image_base64", request.getImageBase64(), FraudRequest.MAX_IMAGE_BASE64_CHARS);
        ensureMaxLength("video_base64", request.getVideoBase64(), FraudRequest.MAX_VIDEO_BASE64_CHARS);

        if (request.getFaceFrames() != null) {
            long nonEmptyFrames = request.getFaceFrames().stream()
                    .filter(f -> f != null && !f.isEmpty())
                    .count();
            if (nonEmptyFrames > FraudRequest.MAX_FACE_FRAMES) {
                throw new BusinessException(BusinessException.BAD_REQUEST,
                        "faceFrames supports at most " + FraudRequest.MAX_FACE_FRAMES + " items");
            }
        }

        List<String> faceImageBase64List = request.getFaceImageBase64List();
        if (faceImageBase64List == null) {
            return;
        }
        if (faceImageBase64List.size() > FraudRequest.MAX_FACE_FRAMES) {
            throw new BusinessException(BusinessException.BAD_REQUEST,
                    "face_image_base64_list supports at most " + FraudRequest.MAX_FACE_FRAMES + " items");
        }
        for (int i = 0; i < faceImageBase64List.size(); i++) {
            ensureMaxLength("face_image_base64_list[" + i + "]",
                    faceImageBase64List.get(i),
                    FraudRequest.MAX_IMAGE_BASE64_CHARS);
        }
    }

    private static void ensureMaxLength(String field, String value, int maxChars) {
        if (value != null && value.length() > maxChars) {
            throw new BusinessException(BusinessException.BAD_REQUEST,
                    field + " length must be <= " + maxChars + " characters");
        }
    }

    /**
     * 二维码预处理器
     * 提取文本并设置回 Request
     */
    private void preprocessQRCode(FraudRequest request, MultipartFile file) {
        try {
            String qrText = QRCodeUtil.readQRCode(file);
            if (qrText != null && !qrText.trim().isEmpty()) {
                // 优先级：如果原 Request 有文本，追加；否则直接设置
                String originalText = request.getText();
                if (originalText == null || originalText.isEmpty()) {
                    request.setText(qrText);
                } else {
                    request.setText(originalText + " " + qrText);
                }
                log.info("【QRCode】识别成功: {}", SensitiveDataMasker.preview(qrText, 120));
            }
        } catch (Exception e) {
            log.error("【QRCode】识别失败: ", e);
            // 失败不抛异常，继续执行文本分析
        }
    }

    private void logWebResponse(FraudRequest request, FraudResponse response, long elapsedMs) {
        String score = String.format(Locale.ROOT, "%.4f", response.getDynamicRiskScore());
        String suggestion = response.getSuggestion() != null ? response.getSuggestion() : "";
        log.info("【Web-响应】完成 | 用户: {} | 会话: {} | 耗时: {} ms | 风险分: {} | 等级: {} | 建议: {}",
                request.getUserId(), request.getSessionId(), elapsedMs, score,
                response.getRiskLevel(), SensitiveDataMasker.preview(suggestion, 200));
    }

    private void logMobileResponse(String deviceId, FraudResponse response) {
        String score = String.format(Locale.ROOT, "%.4f", response.getDynamicRiskScore());
        log.info("【Mobile-响应】| 设备: {} | 等级: {} | 分数: {}",
                deviceId, response.getRiskLevel(), score);
    }

    @GetMapping("/health")
    public Result<String> health() {
        return Result.success("Anti-Fraud Engine (Role A) is Running");
    }

    private void bindUserFromOptionalToken(FraudRequest request, String authHeader) {
        if (request == null) {
            return;
        }
        if (authHeader == null || authHeader.isBlank()) {
            request.setUserId(null);
            return;
        }
        if (!authHeader.startsWith("Bearer ")) {
            throw new BusinessException(401, "Authorization 格式错误");
        }
        String token = authHeader.substring(7);
        String username = authService.getUsernameFromToken(token);
        if (username == null || username.isBlank()) {
            throw new BusinessException(401, "Token 无效或已过期");
        }
        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new BusinessException(401, "Token 对应用户不存在"));
        request.setUserId(user.getUserId());
        log.debug("【Auth】Token 解析成功，绑定用户: {}", user.getUserId());
    }

    private static HttpStatus toHttpStatus(int code) {
        return switch (code) {
            case BusinessException.UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case BusinessException.FORBIDDEN -> HttpStatus.FORBIDDEN;
            case BusinessException.NOT_FOUND -> HttpStatus.NOT_FOUND;
            case BusinessException.INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
            default -> HttpStatus.BAD_REQUEST;
        };
    }
}
