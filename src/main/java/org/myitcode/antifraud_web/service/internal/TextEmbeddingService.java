package org.myitcode.antifraud_web.service.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 轻量本地文本向量化：无需外部 Embedding API，可将摘要/详情持久化后做余弦相似度对比。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TextEmbeddingService {

    public static final int DIMENSION = 64;

    private final ObjectMapper objectMapper;

    public float[] embed(String text) {
        float[] vec = new float[DIMENSION];
        if (text == null || text.isBlank()) {
            return vec;
        }
        String normalized = text.trim().toLowerCase(Locale.ROOT);
        for (String token : tokenize(normalized)) {
            int bucket = stableBucket(token);
            vec[bucket] += 1.0f;
            if (token.length() >= 2) {
                for (int i = 0; i < token.length() - 1; i++) {
                    String bi = token.substring(i, i + 2);
                    vec[stableBucket(bi)] += 0.5f;
                }
            }
        }
        return l2Normalize(vec);
    }

    public String embedToJson(String text) {
        try {
            float[] v = embed(text);
            List<Float> list = new ArrayList<>(v.length);
            for (float f : v) {
                list.add(f);
            }
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            log.warn("向量化 JSON 序列化失败: {}", e.getMessage());
            return null;
        }
    }

    public float[] parseEmbeddingJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<Double> raw = objectMapper.readValue(json, new TypeReference<List<Double>>() {});
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            float[] v = new float[raw.size()];
            for (int i = 0; i < raw.size(); i++) {
                v[i] = raw.get(i) == null ? 0f : raw.get(i).floatValue();
            }
            return l2Normalize(v);
        } catch (Exception e) {
            log.debug("解析 embedding JSON 失败: {}", e.getMessage());
            return null;
        }
    }

    /** 余弦相似度，范围约 [-1, 1] */
    public double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || b.length == 0) {
            return 0.0;
        }
        int len = Math.min(a.length, b.length);
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < len; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        if (na <= 1e-12 || nb <= 1e-12) {
            return 0.0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                cur.append(c);
            } else if (c >= 0x4E00 && c <= 0x9FFF) {
                if (cur.length() > 0) {
                    tokens.add(cur.toString());
                    cur.setLength(0);
                }
                tokens.add(String.valueOf(c));
            } else {
                if (cur.length() > 0) {
                    tokens.add(cur.toString());
                    cur.setLength(0);
                }
            }
        }
        if (cur.length() > 0) {
            tokens.add(cur.toString());
        }
        return tokens;
    }

    private static int stableBucket(String token) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(token.getBytes(StandardCharsets.UTF_8));
            int v = ((h[0] & 0xff) << 8) | (h[1] & 0xff);
            return Math.floorMod(v, DIMENSION);
        } catch (Exception e) {
            return Math.floorMod(token.hashCode(), DIMENSION);
        }
    }

    private static float[] l2Normalize(float[] vec) {
        double sum = 0;
        for (float v : vec) {
            sum += v * v;
        }
        if (sum <= 1e-12) {
            return vec;
        }
        float norm = (float) Math.sqrt(sum);
        for (int i = 0; i < vec.length; i++) {
            vec[i] /= norm;
        }
        return vec;
    }
}
