package org.myitcode.antifraud_web.dto.req;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 【数据传输对象】反诈分析请求
 * 同时兼容 Web 端（含文件上传）和 Mobile 端（JSON 数据）
 */
@Data
public class FraudRequest {

    public static final int MAX_ID_CHARS = 128;
    public static final int MAX_TEXT_CHARS = 50_000;
    public static final int MAX_AUDIO_BASE64_CHARS = 35_000_000;
    public static final int MAX_IMAGE_BASE64_CHARS = 8_000_000;
    public static final int MAX_VIDEO_BASE64_CHARS = 70_000_000;
    public static final int MAX_FACE_FRAMES = 12;
    public static final int MAX_CONTEXT_HISTORY_ITEMS = 50;

    // ================= 基础身份信息 =================
    @Size(max = MAX_ID_CHARS, message = "userId length must be <= 128 characters")
    private String userId;       // 用户ID（如果已登录）
    @Size(max = MAX_ID_CHARS, message = "sessionId length must be <= 128 characters")
    private String sessionId;    // 会话ID
    @Size(max = MAX_ID_CHARS, message = "deviceId length must be <= 128 characters")
    private String deviceId;     // 设备唯一标识（Android端必传，用于长期记忆追踪）
    @Size(max = MAX_ID_CHARS, message = "appVersion length must be <= 128 characters")
    private String appVersion;   // App版本号

    // ================= 核心分析内容 =================
    @Size(max = MAX_TEXT_CHARS, message = "text length must be <= 50000 characters")
    private String text;         // 文本内容（短信、通话记录、OCR文字等）
    private MultipartFile audioData; // 音频文件（Web端 multipart 上传用）

    /** 移动端 JSON：音频纯 Base64（可与 audioData 二选一） */
    @JsonProperty("audio_base64")
    @JsonAlias({"audioBase64"})
    @Size(max = MAX_AUDIO_BASE64_CHARS, message = "audio_base64 is too large")
    private String audioBase64;
    private MultipartFile imageData; // 图片文件（Web 端 multipart 上传用）

    /** Web 端：视频文件；后端一次请求内抽音频走 ASR、抽一帧走 OCR+DF，并与附带图片合并为单条 finalInputText */
    private MultipartFile videoData;

    /** 移动端 JSON：视频纯 Base64 */
    @JsonProperty("video_base64")
    @JsonAlias({"videoBase64"})
    @Size(max = MAX_VIDEO_BASE64_CHARS, message = "video_base64 is too large")
    private String videoBase64;

    /** 移动端 JSON：图片纯 Base64（可与 imageData 二选一） */
    @JsonProperty("image_base64")
    @JsonAlias({"imageBase64"})
    @Size(max = MAX_IMAGE_BASE64_CHARS, message = "image_base64 is too large")
    private String imageBase64;

    // ✅ 人脸照片文件（用于大模型人脸辨伪/深伪检测）
    private MultipartFile faceImage;

    /**
     * Web 多帧：表单可重复字段 {@code faceFrames}，或与 {@link #faceImage} 组合；后端逐帧调 DF 后聚合。
     */
    @Size(max = MAX_FACE_FRAMES, message = "faceFrames supports at most 12 items")
    private List<MultipartFile> faceFrames;

    /**
     * 移动端多帧：多张人脸/视频抽帧的纯 Base64 列表（顺序与抽帧时间一致为佳）。
     */
    @JsonProperty("face_image_base64_list")
    @JsonAlias({"faceImageBase64List"})
    @Size(max = MAX_FACE_FRAMES, message = "face_image_base64_list supports at most 12 items")
    private List<String> faceImageBase64List;

    // ================= 移动端特有字段 =================
    // ✅ 包名（用于识别安装了什么APP，修复编译报错的关键字段）
    @Size(max = MAX_ID_CHARS, message = "packageName length must be <= 128 characters")
    private String packageName;

    // ================= 上下文与行为 =================
    @Size(max = MAX_CONTEXT_HISTORY_ITEMS, message = "contextHistory supports at most 50 items")
    private List<String> contextHistory;   // 上下文历史记录
    private Map<String, Object> behavioralContext; // 行为特征上下文

    // ================= 控制参数 =================
    /**
     * 用户角色（用于命中 risk_strategy_config 个性化阈值）。
     * <ul>
     *   <li>Web {@code multipart/form-data}：表单字段名请使用 {@code userRole}（与 Java 属性一致，Spring 绑定）。</li>
     *   <li>JSON 请求体：可使用 {@code user_role}（推荐）或 {@code userRole}。</li>
     * </ul>
     */
    @JsonProperty("user_role")
    @JsonAlias({"userRole", "userType", "user_type"})
    @Size(max = MAX_ID_CHARS, message = "userRole length must be <= 128 characters")
    private String userRole;
    /**
     * 输入类型：TEXT、IMAGE（含文字截图走 OCR）、AUDIO、VIDEO（上传 {@link #videoData}/{@link #videoBase64}，
     * 服务端单次请求内抽音频 ASR + 关键帧 OCR+DF，并与 {@link #imageData} 附带图 OCR 合并，仅一次大模型调用）。
     * 人像/深伪检测请使用 FACE_IMAGE（或 FACE、PORTRAIT、FACE_DEEPFAKE），与含文字图片区分。
     * 单发 IMAGE（且无单独 faceImage/多帧）时，后端会本地初判「文本截图 vs 肖像」：文本类走 OCR，肖像类走深伪并跳过全文 OCR；不确定时仍走 OCR，且 OCR 极少时会自动补深伪。
     * 多帧深伪可通过 {@link #faceFrames} / {@link #faceImageBase64List} 一次提交由后端聚合。
     */
    @Size(max = MAX_ID_CHARS, message = "inputType length must be <= 128 characters")
    private String inputType;

    // 【新增】数据来源类型：SMS, CALL_LOG, INSTALLED_APP, SCREEN_OCR, CLIPBOARD
    @Size(max = MAX_ID_CHARS, message = "sourceType length must be <= 128 characters")
    private String sourceType;
    @DecimalMin(value = "0.0", message = "deepfakeResult must be >= 0.0")
    @DecimalMax(value = "1.0", message = "deepfakeResult must be <= 1.0")
    private Double deepfakeResult;
}
