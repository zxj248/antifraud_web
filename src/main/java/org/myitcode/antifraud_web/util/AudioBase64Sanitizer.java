package org.myitcode.antifraud_web.util;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * 将各类异常媒体入参规整为「仅表示文件二进制」的纯 Base64（常用于音频/图片：data URL、误传 multipart 等）。
 */
public final class AudioBase64Sanitizer {

    private AudioBase64Sanitizer() {
    }

    public static boolean looksLikeMultipartBody(byte[] data) {
        return data != null && data.length >= 2 && data[0] == '-' && data[1] == '-';
    }

    /**
     * 上传文件字节若实为整段 multipart 原文，则抽出其中第一个文件部分的二进制；否则原样返回。
     */
    public static byte[] toCanonicalAudioFileBytes(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return raw;
        }
        if (!looksLikeMultipartBody(raw)) {
            return raw;
        }
        byte[] inner = extractFirstFilePartFromMultipartBytes(raw);
        return (inner != null && inner.length > 0) ? inner : raw;
    }

    /**
     * 解析 JSON/表单里常见的 data URL、纯 Base64、误传的 multipart 文本，以及「Base64 包了一层 multipart」等形态。
     *
     * @return 音频文件的原始字节；无法解析时返回 null
     */
    public static byte[] parseAudioFieldToFileBytes(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String t = input.trim();
        t = stripDataUrlPrefix(t);
        t = t.replaceAll("\\s+", "");

        if (t.startsWith("--")) {
            byte[] multipartBytes = t.getBytes(StandardCharsets.ISO_8859_1);
            byte[] inner = extractFirstFilePartFromMultipartBytes(multipartBytes);
            return (inner != null && inner.length > 0) ? inner : null;
        }

        byte[] dec = decodeBase64Flexible(t);
        if (dec == null) {
            return null;
        }
        if (dec.length >= 2 && dec[0] == '-' && dec[1] == '-') {
            byte[] inner = extractFirstFilePartFromMultipartBytes(dec);
            return (inner != null && inner.length > 0) ? inner : dec;
        }
        return dec;
    }

    /**
     * 标准 Base64 / URL-safe Base64 / 缺 padding 的片段，尽量解码为原始字节。
     */
    private static byte[] decodeBase64Flexible(String t) {
        String padded = padBase64IfNeeded(t);
        try {
            return Base64.getDecoder().decode(padded);
        } catch (IllegalArgumentException ignored) {
            try {
                return Base64.getUrlDecoder().decode(padBase64IfNeeded(t));
            } catch (IllegalArgumentException ignored2) {
                return null;
            }
        }
    }

    private static String padBase64IfNeeded(String t) {
        int m = t.length() % 4;
        if (m == 0) {
            return t;
        }
        return t + "====".substring(m);
    }

    /**
     * 将已是「音频文件二进制」的字节编码为 JSON 用的纯 Base64（RFC4648、无换行、带标准 padding）。
     */
    public static String encodeFileBytesToPureBase64(byte[] canonicalAudioFileBytes) {
        if (canonicalAudioFileBytes == null || canonicalAudioFileBytes.length == 0) {
            return null;
        }
        return Base64.getEncoder().encodeToString(canonicalAudioFileBytes);
    }

    /**
     * 将可能含 multipart、data URL 的字段规整为「仅含音频文件」的 Base64 字符串（无换行、无前缀）。
     */
    public static String normalizeFieldToPureBase64(String input) {
        byte[] fileBytes = parseAudioFieldToFileBytes(input);
        if (fileBytes == null || fileBytes.length == 0) {
            return null;
        }
        byte[] canonical = toCanonicalAudioFileBytes(fileBytes);
        return Base64.getEncoder().encodeToString(canonical);
    }

    static byte[] extractFirstFilePartFromMultipartBytes(byte[] body) {
        if (body == null || body.length == 0) {
            return body;
        }
        int sep = indexOf(body, new byte[]{'\r', '\n', '\r', '\n'});
        int sepLen = 4;
        if (sep < 0) {
            sep = indexOf(body, new byte[]{'\n', '\n'});
            sepLen = 2;
        }
        if (sep < 0) {
            return body;
        }
        int contentStart = sep + sepLen;
        for (int i = contentStart; i < body.length - 3; i++) {
            if (body[i] == '\r' && body[i + 1] == '\n' && body[i + 2] == '-' && body[i + 3] == '-') {
                return Arrays.copyOfRange(body, contentStart, i);
            }
        }
        return Arrays.copyOfRange(body, contentStart, body.length);
    }

    private static String stripDataUrlPrefix(String s) {
        int idx = s.toLowerCase().indexOf(";base64,");
        if (idx >= 0) {
            return s.substring(idx + ";base64,".length());
        }
        idx = s.toLowerCase().indexOf("base64,");
        if (idx >= 0) {
            return s.substring(idx + "base64,".length());
        }
        return s;
    }

    private static int indexOf(byte[] data, byte[] needle) {
        outer:
        for (int i = 0; i <= data.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
