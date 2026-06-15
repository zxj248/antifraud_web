package org.myitcode.antifraud_web.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 反诈系统统一配置中心
 * 对应 application.yml 中的 antifraud.* 节点
 */
@Data
@Component
@ConfigurationProperties(prefix = "antifraud")
public class AntifraudConfig {


    private Threshold threshold = new Threshold();


    private Scoring scoring = new Scoring();
    private Psychology psychology = new Psychology();
    /** 分层长期记忆、时间衰减、月度画像 */
    private Memory memory = new Memory();

    /** 视频：ffmpeg 抽音频 + 关键帧（需本机安装 ffmpeg） */
    private Video video = new Video();

    @Data
    public static class Video {
        /** ffmpeg 可执行文件路径或命令名 */
        private String ffmpegPath = "ffmpeg";
        /** 截取关键帧的时间点（秒），相对片头 */
        private double keyframeOffsetSeconds = 1.0;
        /** 视频时间轴抽帧间隔（秒） */
        private double timelineFrameIntervalSeconds = 2.0;
        /** 单个视频最多抽取多少帧进入时间轴证据 */
        private int timelineMaxFrames = 6;
        /** 为 false 时拒绝解析视频，避免无 ffmpeg 环境误调用 */
        private boolean enabled = true;
    }

    @Data
    public static class Threshold {

        private double highRisk;
    }

    @Data
    public static class Scoring {
        private long memoryRetentionDays = 90;
        private double highRiskThreshold = 0.62;
        private Weight weight = new Weight();
        private Alpha alpha = new Alpha();
        /**
         * 当模型 JSON 的 confidence 偏低，但正文写了「风险评分：9分」等 1–10 分制结论时，
         * 将综合分与策略阈值对齐，避免「正文高危、接口仍 SAFE」。
         */
        private NarrativeRisk narrativeRisk = new NarrativeRisk();
    }

    @Data
    public static class NarrativeRisk {
        private boolean enabled = true;
        /** ≥ 该分值（1–10）：综合分至少达到告警阈值（触发 HIGH / 预警） */
        private int warnAtPoints = 5;
        /** ≥ 该分值：综合分至少达到告警与阻断的中点（强预警） */
        private int strongWarnAtPoints = 7;
        /** ≥ 该分值：综合分至少达到阻断阈值 */
        private int blockAtPoints = 8;
    }

    @Data
    public static class Weight {
        private double confidence = 0.4;
        private double accumulated = 0.6;
    }

    @Data
    public static class Alpha {
        @JsonProperty("new")
        private double newScore = 0.3;

        @JsonProperty("old")
        private double oldScore = 0.7;
    }

    @Data
    public static class Psychology {
        private double scoreIncrement = 5.0;
        private double credulityIncrement = 2.0;
        private double maxScore = 100.0;
        private double totalScoreAlpha = 0.3;
    }

    @Data
    public static class Memory {
        /** 近期层：加载最近 N 天内全部记录的上限 */
        private int recentDays = 7;
        private int recentMaxRecords = 200;
        /** 关键层：impactScore >= 该值的记录全量加载（跨半年） */
        private double criticalImpactThreshold = 0.8;
        private int criticalMaxRecords = 100;
        /** 中期层：每月取 1 条代表，回溯月数 */
        private int monthlyLookbackMonths = 12;
        private int monthlyMaxRecords = 12;
        /** 合并去重后注入会话的上限 */
        private int sessionMaxTotal = 120;
        /** 指数衰减半衰期（天） */
        private int decayHalfLifeDays = 30;
        /** 近 N 天内记录权重乘数 */
        private int recentBoostDays = 7;
        private double recentBoostMultiplier = 2.0;
        /** 月度画像语义偏离预警：1 - cosineSimilarity > 阈值 时提示 */
        private double profileDriftThreshold = 0.35;
        private boolean monthlySnapshotEnabled = true;
        /** 当前输入 vs 约 N 个月前记忆向量的实时偏离检测 */
        private boolean semanticDriftEnabled = true;
        private int semanticDriftLookbackMonths = 6;
        /** 在目标时点 ± 窗口天内选取最接近的记忆作为基线 */
        private int semanticDriftWindowDays = 45;
        /** 1 - cosineSimilarity >= 阈值时写入预警 hint */
        private double semanticDriftThreshold = 0.40;
        private int semanticDriftMinInputChars = 10;
    }
}
