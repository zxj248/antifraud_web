package org.myitcode.antifraud_web.service.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.myitcode.antifraud_web.dto.resp.ImageUploadResponse;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImageUploadServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void uploadValidPngReturnsPublicUrlAndSavesFile() throws Exception {
        ImageUploadService service = newService();
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "cover.png",
                "image/png",
                pngHeader()
        );

        ImageUploadResponse response = service.uploadImage(file);

        assertTrue(response.getUrl().startsWith("/uploads/images/"));
        assertTrue(response.getUrl().endsWith(".png"));
        assertEquals("image/png", response.getContentType());
        assertEquals(file.getSize(), response.getSize());
        assertTrue(Files.exists(tempDir.resolve(response.getRelativePath())));
    }

    @Test
    void uploadRejectsNonImageContentType() {
        ImageUploadService service = newService();
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "cover.txt",
                "text/plain",
                "not an image".getBytes(StandardCharsets.UTF_8)
        );

        assertThrows(BusinessException.class, () -> service.uploadImage(file));
    }

    private ImageUploadService newService() {
        ImageUploadService service = new ImageUploadService();
        ReflectionTestUtils.setField(service, "uploadBaseDir", tempDir.toString());
        ReflectionTestUtils.setField(service, "uploadPublicPrefix", "/uploads");
        ReflectionTestUtils.setField(service, "maxImageSizeBytes", 1024L);
        return service;
    }

    private static byte[] pngHeader() {
        return new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47,
                0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x00
        };
    }
}
