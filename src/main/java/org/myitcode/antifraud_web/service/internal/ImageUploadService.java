package org.myitcode.antifraud_web.service.internal;

import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.dto.resp.ImageUploadResponse;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
public class ImageUploadService {

    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif");
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "image/jpeg",
            "image/png",
            "image/webp",
            "image/gif"
    );

    @Value("${app.upload.base-dir:uploads}")
    private String uploadBaseDir;

    @Value("${app.upload.public-prefix:/uploads}")
    private String uploadPublicPrefix;

    @Value("${app.upload.image.max-size-bytes:5242880}")
    private long maxImageSizeBytes;

    public ImageUploadResponse uploadImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "请选择要上传的图片");
        }
        if (file.getSize() > maxImageSizeBytes) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "图片大小不能超过 " + maxImageSizeBytes + " bytes");
        }

        String contentType = normalize(file.getContentType());
        if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "仅支持 JPG、PNG、WEBP、GIF 图片");
        }

        String extension = extensionFromFilename(file.getOriginalFilename());
        if (extension == null || extension.isBlank()) {
            extension = extensionFromContentType(contentType);
        }
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "图片扩展名仅支持 jpg、jpeg、png、webp、gif");
        }
        if (!looksLikeImage(file, contentType)) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "文件内容与图片格式不匹配");
        }

        String day = LocalDate.now().format(DAY_FORMAT);
        String filename = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        String relativePath = "images/" + day + "/" + filename;
        Path target = Path.of(uploadBaseDir).toAbsolutePath().normalize()
                .resolve("images")
                .resolve(day)
                .resolve(filename)
                .normalize();

        try {
            Files.createDirectories(target.getParent());
            file.transferTo(target);
        } catch (IOException e) {
            log.warn("Image upload failed: {}", e.getMessage(), e);
            throw new BusinessException(BusinessException.INTERNAL_ERROR, "图片保存失败，请稍后重试", e);
        }

        String url = normalizePublicPrefix(uploadPublicPrefix) + "/" + relativePath;
        return ImageUploadResponse.builder()
                .url(url)
                .filename(filename)
                .originalFilename(file.getOriginalFilename())
                .contentType(contentType)
                .size(file.getSize())
                .relativePath(relativePath)
                .build();
    }

    private static boolean looksLikeImage(MultipartFile file, String contentType) {
        byte[] header = readHeader(file);
        if ("image/jpeg".equals(contentType)) {
            return header.length >= 3
                    && (header[0] & 0xFF) == 0xFF
                    && (header[1] & 0xFF) == 0xD8
                    && (header[2] & 0xFF) == 0xFF;
        }
        if ("image/png".equals(contentType)) {
            return header.length >= 8
                    && (header[0] & 0xFF) == 0x89
                    && header[1] == 0x50
                    && header[2] == 0x4E
                    && header[3] == 0x47
                    && header[4] == 0x0D
                    && header[5] == 0x0A
                    && header[6] == 0x1A
                    && header[7] == 0x0A;
        }
        if ("image/gif".equals(contentType)) {
            return header.length >= 6
                    && header[0] == 0x47
                    && header[1] == 0x49
                    && header[2] == 0x46
                    && header[3] == 0x38
                    && (header[4] == 0x37 || header[4] == 0x39)
                    && header[5] == 0x61;
        }
        if ("image/webp".equals(contentType)) {
            return header.length >= 12
                    && header[0] == 0x52
                    && header[1] == 0x49
                    && header[2] == 0x46
                    && header[3] == 0x46
                    && header[8] == 0x57
                    && header[9] == 0x45
                    && header[10] == 0x42
                    && header[11] == 0x50;
        }
        return false;
    }

    private static byte[] readHeader(MultipartFile file) {
        try (InputStream input = file.getInputStream()) {
            return input.readNBytes(12);
        } catch (IOException e) {
            throw new BusinessException(BusinessException.BAD_REQUEST, "无法读取图片内容", e);
        }
    }

    private static String extensionFromFilename(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return null;
        }
        int dot = originalFilename.lastIndexOf('.');
        if (dot < 0 || dot == originalFilename.length() - 1) {
            return null;
        }
        return normalize(originalFilename.substring(dot + 1));
    }

    private static String extensionFromContentType(String contentType) {
        return switch (contentType) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            case "image/gif" -> "gif";
            default -> "";
        };
    }

    private static String normalizePublicPrefix(String raw) {
        String prefix = raw == null || raw.isBlank() ? "/uploads" : raw.trim();
        if (!prefix.startsWith("/")) {
            prefix = "/" + prefix;
        }
        while (prefix.endsWith("/") && prefix.length() > 1) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }
        return prefix;
    }

    private static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }
}
