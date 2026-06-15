package org.myitcode.antifraud_web.service.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.IntegrationsConfig;
import org.myitcode.antifraud_web.config.ModelConfig;
import org.myitcode.antifraud_web.dto.model.AvSyncReport;
import org.myitcode.antifraud_web.dto.model.AvSyncSegment;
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
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Component
public class AudioVisualSyncService {

    private final RestTemplate restTemplate;
    private final IntegrationsConfig integrationsConfig;
    private final ModelConfig modelConfig;
    private final ObjectMapper objectMapper;

    public AudioVisualSyncService(
            @Qualifier("deepfakeRestTemplate") RestTemplate restTemplate,
            IntegrationsConfig integrationsConfig,
            ModelConfig modelConfig,
            ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.integrationsConfig = integrationsConfig;
        this.modelConfig = modelConfig;
        this.objectMapper = objectMapper;
    }

    public AvSyncReport analyze(byte[] videoBytes, String originalFilename, String transcript, String asrSubtitle) {
        if (videoBytes == null || videoBytes.length == 0) {
            return AvSyncReport.unknown("视频为空，无法执行音画同步检测。");
        }
        IntegrationsConfig.AvSync cfg = integrationsConfig.getAvSync();
        if (cfg == null || cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
            return AvSyncReport.unknown("音画同步模型服务未配置（integrations.av-sync.base-url 为空）。");
        }

        String url = UriComponentsBuilder.fromUriString(cfg.getBaseUrl().trim())
                .path(normalizePath(cfg.getAnalyzePath(), "/avsync/analyze"))
                .build()
                .toUriString();
        try {
            ResponseEntity<Map<String, Object>> response = cfg.isUseJsonBody()
                    ? exchangeJson(url, videoBytes, originalFilename, transcript, asrSubtitle)
                    : exchangeMultipart(url, videoBytes, originalFilename, transcript, asrSubtitle, cfg.getMultipartField());
            if (response == null || !response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return AvSyncReport.unknown("音画同步模型未返回有效结果。");
            }
            return parseReport(response.getBody());
        } catch (HttpStatusCodeException e) {
            String body = e.getResponseBodyAsString();
            log.warn("音画同步模型 HTTP {} | body={}", e.getStatusCode(), SensitiveDataMasker.preview(body, 400));
            return AvSyncReport.unknown("音画同步模型 HTTP 调用失败：" + e.getStatusCode());
        } catch (Exception e) {
            log.warn("音画同步模型调用失败: {}", e.toString());
            return AvSyncReport.unknown("音画同步模型调用失败：" + e.getMessage());
        }
    }

    private ResponseEntity<Map<String, Object>> exchangeJson(
            String url,
            byte[] videoBytes,
            String originalFilename,
            String transcript,
            String asrSubtitle) {
        Map<String, Object> body = Map.of(
                "video_base64", Base64.getEncoder().encodeToString(videoBytes),
                "filename", safeFilename(originalFilename),
                "transcript", transcript == null ? "" : transcript,
                "asr_subtitle", asrSubtitle == null ? "" : asrSubtitle
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        applyAuth(headers);
        return restTemplate.exchange(
                url,
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                new ParameterizedTypeReference<Map<String, Object>>() {}
        );
    }

    private ResponseEntity<Map<String, Object>> exchangeMultipart(
            String url,
            byte[] videoBytes,
            String originalFilename,
            String transcript,
            String asrSubtitle,
            String multipartField) {
        String partName = (multipartField == null || multipartField.isBlank()) ? "video" : multipartField.trim();
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part(partName, new ByteArrayResource(videoBytes) {
            @Override
            public String getFilename() {
                return safeFilename(originalFilename);
            }
        }).contentType(MediaType.APPLICATION_OCTET_STREAM);
        builder.part("transcript", transcript == null ? "" : transcript);
        builder.part("asr_subtitle", asrSubtitle == null ? "" : asrSubtitle);
        MultiValueMap<String, HttpEntity<?>> body = builder.build();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        applyAuth(headers);
        return restTemplate.exchange(
                url,
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                new ParameterizedTypeReference<Map<String, Object>>() {}
        );
    }

    private AvSyncReport parseReport(Map<String, Object> raw) {
        Map<String, Object> payload = unwrapPayload(raw);
        AvSyncReport report = new AvSyncReport();
        report.setStatus(normalizeStatus(asString(first(payload,
                "status", "av_sync_status", "sync_status", "label", "result"))));
        report.setOverallScore(asDouble(first(payload,
                "overall_score", "overallScore", "sync_score", "syncScore", "score", "confidence")));
        report.setMaxOffsetMs(asDouble(first(payload,
                "max_offset_ms", "maxOffsetMs", "offset_ms", "offsetMs", "audio_video_offset_ms")));
        report.setReason(asString(first(payload, "reason", "message", "detail", "summary")));
        report.setSuspectSegments(parseSegments(first(payload,
                "suspect_segments", "suspectSegments", "segments", "events", "timeline")));

        if (report.getStatus() == null || report.getStatus().isBlank()) {
            report.setStatus(inferStatus(report));
        }
        if (report.getReason() == null || report.getReason().isBlank()) {
            report.setReason(defaultReason(report.getStatus()));
        }
        return report;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> unwrapPayload(Map<String, Object> raw) {
        if (raw == null) {
            return Map.of();
        }
        for (String key : List.of("data", "result", "payload", "av_sync", "avSync")) {
            Object child = raw.get(key);
            if (child instanceof Map<?, ?> map) {
                return (Map<String, Object>) map;
            }
        }
        return raw;
    }

    private List<AvSyncSegment> parseSegments(Object rawSegments) {
        if (!(rawSegments instanceof List<?> list) || list.isEmpty()) {
            return new ArrayList<>();
        }
        List<AvSyncSegment> segments = objectMapper.convertValue(
                list, new TypeReference<List<AvSyncSegment>>() {});
        for (AvSyncSegment seg : segments) {
            if (seg == null) {
                continue;
            }
            if (seg.getStatus() == null || seg.getStatus().isBlank()) {
                seg.setStatus(inferSegmentStatus(seg));
            } else {
                seg.setStatus(normalizeStatus(seg.getStatus()));
            }
        }
        return segments;
    }

    private static String inferStatus(AvSyncReport report) {
        if (report.getSuspectSegments() != null && !report.getSuspectSegments().isEmpty()) {
            return "SUSPECT";
        }
        if (report.getOverallScore() != null && report.getOverallScore() >= 0.65) {
            return "OK";
        }
        if (report.getOverallScore() != null) {
            return "SUSPECT";
        }
        return "UNKNOWN";
    }

    private static String inferSegmentStatus(AvSyncSegment seg) {
        if (seg.getSyncScore() != null && seg.getSyncScore() >= 0.65) {
            return "OK";
        }
        return "SUSPECT";
    }

    private static String normalizeStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.contains("SUSPECT") || s.contains("MISMATCH") || s.contains("DESYNC") || s.contains("FAIL")) {
            return "SUSPECT";
        }
        if (s.contains("OK") || s.contains("PASS") || s.contains("SYNC")) {
            return "OK";
        }
        if (s.contains("UNKNOWN") || s.contains("NO_")) {
            return "UNKNOWN";
        }
        return s;
    }

    private static String defaultReason(String status) {
        if ("OK".equals(status)) {
            return "音画同步模型未发现明显异常。";
        }
        if ("SUSPECT".equals(status)) {
            return "音画同步模型检测到疑似不同步片段。";
        }
        return "音画同步状态未知。";
    }

    private void applyAuth(HttpHeaders headers) {
        String apiKey = Optional.ofNullable(modelConfig.getApi()).map(ModelConfig.Api::getKey).orElse(null);
        if (apiKey != null && !apiKey.isBlank()) {
            headers.setBearerAuth(apiKey);
            headers.set("X-API-KEY", apiKey);
            headers.set("api-key", apiKey);
        }
    }

    private static String normalizePath(String path, String fallback) {
        String p = path == null || path.isBlank() ? fallback : path.trim();
        return p.startsWith("/") ? p : "/" + p;
    }

    private static String safeFilename(String originalFilename) {
        return originalFilename == null || originalFilename.isBlank() ? "upload.mp4" : originalFilename;
    }

    private static Object first(Map<String, Object> map, String... keys) {
        if (map == null) {
            return null;
        }
        for (String key : keys) {
            if (map.containsKey(key)) {
                return map.get(key);
            }
        }
        return null;
    }

    private static String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Double asDouble(Object v) {
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
