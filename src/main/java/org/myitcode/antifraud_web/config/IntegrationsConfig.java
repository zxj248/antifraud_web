package org.myitcode.antifraud_web.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 外部集成服务配置（将 URL 等从代码中移除）
 */
@Data
@Component
@ConfigurationProperties(prefix = "integrations")
public class IntegrationsConfig {

    private Rag rag = new Rag();
    private Deepfake deepfake = new Deepfake();
    /**
     * ASR（语音→文字）：在 {@code model.service.url} 下调用转写接口（与通用大模型研判、ATF 语言侧能力区分）。
     */
    private Asr asr = new Asr();
    /** 图片 OCR：与 ASR 对称，可改为 JSON 传 {@code image_base64}。 */
    private Ocr ocr = new Ocr();
    private AvSync avSync = new AvSync();

    /** 本地 TextCNN 初筛（E:\\antifraud\\cnn\\serve.py） */
    private Cnn cnn = new Cnn();

    @Data
    public static class Rag {
        /**
         * Python RAG 服务更新接口完整地址
         * 例如：http://localhost:5000/rag/update
         */
        private String updateUrl;
        private AutoIntel autoIntel = new AutoIntel();
    }

    @Data
    public static class AutoIntel {
        private boolean enabled = false;
        private String cron = "0 0 3 * * ?";
        private boolean autoPushLowRisk = true;
        private double minQualityScore = 0.58;
        private double manualReviewImpactThreshold = 0.72;
        private int maxItemsPerRun = 20;
        private java.util.List<IntelSource> sources = new java.util.ArrayList<>();
    }

    @Data
    public static class IntelSource {
        private String name;
        private String url;
        private String type = "OFFICIAL";
        private double trustScore = 0.8;
    }

    @Data
    public static class Deepfake {
        /**
         * Deepfake 服务基础地址
         * 例如：http://localhost:5000
         */
        private String baseUrl;
        /**
         * 为 true（默认）：与远端 {@code DeepFakeRequest} 一致，仅 POST JSON {@code {"image_base64":"..."}} 并带 {@code model.api.key}。
         * 为 false 时使用 multipart（仅在不兼容 JSON 的旧服务时关闭）。
         */
        private boolean useJsonBody = true;
        /**
         * {@code useJsonBody=false} 时 multipart 文件字段名。
         */
        private String multipartField = "file";
    }

    @Data
    public static class Asr {
        /**
         * 语音转文字 HTTP 路径（拼在 {@code model.service.url} 后）。默认 {@code /asr/recognize}；
         * 若转写服务单独路径可改为如 {@code /atf/asr}（仍以 ASR 语义为准）。
         */
        private String recognizePath = "/asr/recognize";
        /**
         * 为 true 时使用 {@code application/json} 发送 {@code audio_base64}（纯 Base64），
         * 与常见「误把 multipart 当 Base64」的 Python ASR 对齐；为 false 时用 multipart 上传。
         */
        private boolean useJsonBody = false;
        /**
         * multipart 模式下表单字段名，常见 {@code file} 或 {@code audio}（仅作用于语音转写请求）。
         */
        private String multipartField = "file";

        /**
         * ASR JSON 中「字幕表 / SRT 时间轴」字段名（逗号分隔，先写更具体的键）。命中且同时命中说话人 1/2 时，
         * 该段全文仅写入 {@link org.myitcode.antifraud_web.dto.model.ModelInputContext#getAsrSubtitleForStorage()} 供落库，不进入大模型 user_input。
         * 默认兼容键名 {@code 1}（与说话人文本键 {@code 2}、{@code 3} 成套）。
         */
        private String subtitleStorageJsonKeys =
                "subtitle_table,subtitle_srt,subtitleTable,srt_subtitle,srt_text,字幕表,1";

        /**
         * 喂给大模型的「说话人 1」正文键名（逗号分隔）。默认含 {@code 2}（与字幕键 {@code 1}、说话人 2 键 {@code 3} 成套）。
         */
        private String speaker1LlmJsonKeys =
                "2,speaker_1,speaker1,spk_0,spk0_text,text_speaker_1,dialogue_speaker1,说话人1";

        /**
         * 喂给大模型的「说话人 2」正文键名（逗号分隔）。默认含 {@code 3}。
         */
        private String speaker2LlmJsonKeys =
                "3,speaker_2,speaker2,spk_1,spk1_text,text_speaker_2,dialogue_speaker2,说话人2";
    }

    @Data
    public static class Ocr {
        /**
         * 图片抽字 HTTP 路径（拼在 {@code model.service.url} 后）。默认 {@code /ocr/extract}。
         */
        private String extractPath = "/ocr/extract";
        /**
         * 为 true 时使用 {@code application/json} 发送 {@code image_base64}（纯 Base64），
         * 与 {@link Asr#useJsonBody}、Python FastAPI 常见入参一致；为 false 时用 multipart 上传。
         */
        private boolean useJsonBody = true;
        /**
         * multipart 模式下表单字段名，常见 {@code file} 或 {@code image}（仅作用于 OCR 请求）。
         */
        private String multipartField = "file";
    }

    @Data
    public static class AvSync {
        private String baseUrl = "";
        private String analyzePath = "/avsync/analyze";
        private boolean useJsonBody = true;
        private String multipartField = "video";
    }

    @Data
    public static class Cnn {
        /**
         * 为 true 时先调本地 TextCNN 初筛；若判定「非诈骗」则直接返回 SAFE，不再请求通用大模型研判。
         * 调用失败或未配置地址时自动降级走后续链路（含大模型）。
         */
        private boolean enabled = false;
        /** 例如 http://127.0.0.1:18888 */
        private String baseUrl = "http://127.0.0.1:18888";
        private int connectTimeoutMs = 3000;
        /** 本地 CNN 首次推理可能较慢，默认与 model.api.read-timeout 量级一致 */
        private int readTimeoutMs = 30_000;
        /** 与 Python 侧 score 大于 threshold 一致 */
        private double fraudThreshold = 0.5;
        /** 低于该字数的 finalInputText 不走 CNN（避免噪声） */
        private int minTextChars = 8;
    }
}
