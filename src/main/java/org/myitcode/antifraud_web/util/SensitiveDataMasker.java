package org.myitcode.antifraud_web.util;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Masks sensitive user material before writing ordinary application logs.
 */
public final class SensitiveDataMasker {

    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<![0-9Xx])(\\d{6})\\d{8}(\\d{3}[0-9Xx])(?![0-9Xx])");
    private static final Pattern BANK_CARD = Pattern.compile("(?<!\\d)(\\d{4})\\d{8,12}(\\d{4})(?!\\d)");
    private static final Pattern VERIFY_CODE = Pattern.compile("(?i)(验证码|校验码|动态码|code)\\s*[:：]?\\s*([0-9]{4,8})");

    private SensitiveDataMasker() {
    }

    public static String mask(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String out = PHONE.matcher(raw).replaceAll("$1****$2");
        out = ID_CARD.matcher(out).replaceAll("$1********$2");
        out = BANK_CARD.matcher(out).replaceAll("$1********$2");
        out = VERIFY_CODE.matcher(out).replaceAll("$1: ******");
        return out;
    }

    public static String preview(String raw, int maxChars) {
        if (raw == null) {
            return null;
        }
        String compact = mask(raw)
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replace('\n', ' ')
                .trim();
        if (maxChars <= 0 || compact.length() <= maxChars) {
            return compact;
        }
        return compact.substring(0, maxChars) + "…";
    }

    public static String sha256Short(String raw) {
        if (raw == null) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < Math.min(8, bytes.length); i++) {
                sb.append(String.format("%02x", bytes[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }
}
