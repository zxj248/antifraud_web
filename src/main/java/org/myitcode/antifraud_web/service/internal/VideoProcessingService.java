package org.myitcode.antifraud_web.service.internal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.config.AntifraudConfig;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
@RequiredArgsConstructor
public class VideoProcessingService {

    private static final int FFMPEG_TIMEOUT_SECONDS = 120;
    private static final Pattern DURATION_PATTERN =
            Pattern.compile("Duration:\\s*(\\d{2}):(\\d{2}):(\\d{2}(?:\\.\\d+)?)");
    private static final Pattern FPS_PATTERN =
            Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s+fps");

    private final AntifraudConfig antifraudConfig;

    public record VideoMetadata(
            Double durationSec,
            Double fps,
            Boolean hasAudio,
            Boolean hasVideo,
            Integer estimatedFrameCount
    ) {}

    public record TimedFrame(double timestampSec, byte[] pngBytes) {}

    /**
     * Keeps the old audioWavBytes/framePngBytes accessors while adding a sampled frame timeline.
     */
    public record VideoExtractResult(
            byte[] audioWavBytes,
            byte[] framePngBytes,
            VideoMetadata metadata,
            List<TimedFrame> frames
    ) {}

    public VideoExtractResult extract(byte[] videoBytes, String originalFilename) throws IOException, InterruptedException {
        if (videoBytes == null || videoBytes.length == 0) {
            throw new IOException("视频为空");
        }
        if (!antifraudConfig.getVideo().isEnabled()) {
            throw new IOException("未启用视频解析（antifraud.video.enabled=false）");
        }

        String ffmpeg = antifraudConfig.getVideo().getFfmpegPath();
        if (ffmpeg == null || ffmpeg.isBlank()) {
            ffmpeg = "ffmpeg";
        }

        String ext = extensionFromFilename(originalFilename);
        Path dir = Files.createTempDirectory("af-video-");
        Path input = dir.resolve("in" + ext);
        Path wav = dir.resolve("audio.wav");
        Path frameDir = dir.resolve("frames");
        try {
            Files.createDirectories(frameDir);
            Files.write(input, videoBytes);

            VideoMetadata metadata = probeVideoMetadata(ffmpeg, input);
            byte[] wavBytes = extractAudioIfPresent(ffmpeg, input, wav, metadata);

            List<TimedFrame> frames = extractTimelineFrames(ffmpeg, input, frameDir, metadata);
            if (frames.isEmpty()) {
                throw new IOException("抽取的视频帧为空");
            }
            byte[] representative = chooseRepresentativeFrame(frames).pngBytes();

            return new VideoExtractResult(wavBytes, representative, metadata, List.copyOf(frames));
        } finally {
            deleteRecursiveQuiet(dir);
        }
    }

    private byte[] extractAudioIfPresent(String ffmpeg, Path input, Path wav, VideoMetadata metadata)
            throws IOException, InterruptedException {
        if (Boolean.FALSE.equals(metadata.hasAudio())) {
            log.info("视频元数据未发现音轨，跳过音频抽取");
            return new byte[0];
        }
        try {
            runFfmpeg(
                    ffmpeg,
                    "-y", "-i", input.toAbsolutePath().toString(),
                    "-vn",
                    "-acodec", "pcm_s16le", "-ar", "16000", "-ac", "1",
                    "-f", "wav",
                    wav.toAbsolutePath().toString()
            );
            byte[] wavBytes = Files.exists(wav) ? Files.readAllBytes(wav) : new byte[0];
            if (wavBytes.length == 0) {
                log.warn("视频音频抽取结果为空，将继续执行视觉时间轴分析");
            }
            return wavBytes;
        } catch (IOException e) {
            log.warn("视频音频抽取失败，将继续执行视觉时间轴分析: {}", e.getMessage());
            return new byte[0];
        }
    }

    private List<TimedFrame> extractTimelineFrames(String ffmpeg, Path input, Path frameDir, VideoMetadata metadata)
            throws IOException, InterruptedException {
        List<TimedFrame> frames = new ArrayList<>();
        List<Double> timestamps = selectFrameTimestamps(metadata.durationSec());
        for (int i = 0; i < timestamps.size(); i++) {
            double ts = timestamps.get(i);
            Path png = frameDir.resolve(String.format(Locale.ROOT, "frame_%03d.png", i));
            try {
                runFfmpeg(
                        ffmpeg,
                        "-y", "-ss", formatSeconds(ts), "-i", input.toAbsolutePath().toString(),
                        "-vframes", "1",
                        "-f", "image2",
                        png.toAbsolutePath().toString()
                );
                if (Files.exists(png) && Files.size(png) > 0) {
                    frames.add(new TimedFrame(ts, Files.readAllBytes(png)));
                }
            } catch (IOException e) {
                log.warn("抽取视频帧失败 ts={}s: {}", formatSeconds(ts), e.getMessage());
            }
        }
        return frames;
    }

    private List<Double> selectFrameTimestamps(Double durationSec) {
        AntifraudConfig.Video cfg = antifraudConfig.getVideo();
        double keyOffset = Math.max(0.1, cfg.getKeyframeOffsetSeconds());
        double interval = Math.max(0.5, cfg.getTimelineFrameIntervalSeconds());
        int maxFrames = Math.max(1, cfg.getTimelineMaxFrames());

        List<Double> out = new ArrayList<>();
        if (durationSec == null || durationSec <= 0.0) {
            out.add(keyOffset);
            return out;
        }

        double safeEnd = Math.max(0.1, durationSec - 0.05);
        double start = Math.min(keyOffset, safeEnd);
        for (double t = start; t <= safeEnd && out.size() < maxFrames; t += interval) {
            addTimestamp(out, t);
        }
        if (out.isEmpty()) {
            addTimestamp(out, Math.min(0.1, safeEnd));
        }
        return out;
    }

    private static void addTimestamp(List<Double> out, double ts) {
        double rounded = Math.max(0.0, Math.round(ts * 1000.0) / 1000.0);
        for (Double existing : out) {
            if (Math.abs(existing - rounded) < 0.001) {
                return;
            }
        }
        out.add(rounded);
    }

    private TimedFrame chooseRepresentativeFrame(List<TimedFrame> frames) {
        double keyOffset = Math.max(0.1, antifraudConfig.getVideo().getKeyframeOffsetSeconds());
        TimedFrame best = frames.get(0);
        double bestDelta = Math.abs(best.timestampSec() - keyOffset);
        for (TimedFrame frame : frames) {
            double d = Math.abs(frame.timestampSec() - keyOffset);
            if (d < bestDelta) {
                best = frame;
                bestDelta = d;
            }
        }
        return best;
    }

    private VideoMetadata probeVideoMetadata(String ffmpeg, Path input) throws IOException, InterruptedException {
        ProcessOutput out = runProcess(List.of(ffmpeg, "-i", input.toAbsolutePath().toString()), false);
        String text = out.output();
        Double duration = parseDuration(text);
        Double fps = parseFps(text);
        Boolean hasAudio = text.contains("Audio:");
        Boolean hasVideo = text.contains("Video:");
        Integer estimatedFrames = null;
        if (duration != null && fps != null && duration > 0.0 && fps > 0.0) {
            estimatedFrames = (int) Math.round(duration * fps);
        }
        return new VideoMetadata(duration, fps, hasAudio, hasVideo, estimatedFrames);
    }

    private static Double parseDuration(String text) {
        Matcher m = DURATION_PATTERN.matcher(text == null ? "" : text);
        if (!m.find()) {
            return null;
        }
        double h = Double.parseDouble(m.group(1));
        double min = Double.parseDouble(m.group(2));
        double sec = Double.parseDouble(m.group(3));
        return h * 3600.0 + min * 60.0 + sec;
    }

    private static Double parseFps(String text) {
        Matcher m = FPS_PATTERN.matcher(text == null ? "" : text);
        if (!m.find()) {
            return null;
        }
        try {
            return Double.parseDouble(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String formatSeconds(double sec) {
        return String.format(Locale.ROOT, "%.3f", sec);
    }

    private void runFfmpeg(String ffmpeg, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpeg);
        for (String a : args) {
            cmd.add(a);
        }
        ProcessOutput out = runProcess(cmd, true);
        if (out.exitCode() != 0) {
            throw new IOException("ffmpeg 执行失败，退出码=" + out.exitCode());
        }
    }

    private ProcessOutput runProcess(List<String> cmd, boolean requireSuccess) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        ExecutorService outputReader = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "ffmpeg-output-reader");
            t.setDaemon(true);
            return t;
        });
        Future<byte[]> outputFuture = outputReader.submit(() -> p.getInputStream().readAllBytes());
        boolean finished = false;
        try {
            finished = p.waitFor(FFMPEG_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                outputFuture.cancel(true);
                throw new IOException("ffmpeg 超时");
            }
            int code = p.exitValue();
            byte[] out = readProcessOutput(outputFuture);
            String text = new String(out, StandardCharsets.UTF_8).trim();
            if (requireSuccess && code != 0) {
                String snippet = text.length() > 800 ? text.substring(0, 800) + "..." : text;
                log.warn("ffmpeg 退出码 {} | {}", code, snippet);
                throw new IOException("ffmpeg 执行失败，退出码=" + code);
            }
            return new ProcessOutput(code, text);
        } finally {
            if (!finished) {
                p.destroyForcibly();
            }
            outputReader.shutdownNow();
        }
    }

    private static byte[] readProcessOutput(Future<byte[]> outputFuture) throws IOException, InterruptedException {
        try {
            return outputFuture.get(5, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("读取 ffmpeg 输出失败", cause);
        } catch (TimeoutException e) {
            throw new IOException("读取 ffmpeg 输出超时", e);
        }
    }

    private record ProcessOutput(int exitCode, String output) {}

    private static String extensionFromFilename(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return ".mp4";
        }
        int i = originalFilename.lastIndexOf('.');
        if (i < 0 || i >= originalFilename.length() - 1) {
            return ".mp4";
        }
        return originalFilename.substring(i).toLowerCase(Locale.ROOT);
    }

    private static void deleteRecursiveQuiet(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try {
            try (var walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                        // ignore
                    }
                });
            }
        } catch (IOException e) {
            log.debug("清理临时目录失败: {}", root, e);
        }
    }
}
