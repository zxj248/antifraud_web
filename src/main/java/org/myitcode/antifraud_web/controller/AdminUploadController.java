package org.myitcode.antifraud_web.controller;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.common.Result;
import org.myitcode.antifraud_web.dto.resp.ImageUploadResponse;
import org.myitcode.antifraud_web.service.internal.AdminAuthGuard;
import org.myitcode.antifraud_web.service.internal.ImageUploadService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/admin/uploads")
@RequiredArgsConstructor
public class AdminUploadController {

    private final AdminAuthGuard adminAuthGuard;
    private final ImageUploadService imageUploadService;

    @PostMapping(value = "/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ImageUploadResponse> uploadImage(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "image", required = false) MultipartFile image) {
        adminAuthGuard.requireAdmin(authHeader);
        return Result.success(imageUploadService.uploadImage(firstNonEmpty(file, image)));
    }

    private static MultipartFile firstNonEmpty(MultipartFile file, MultipartFile image) {
        if (file != null && !file.isEmpty()) {
            return file;
        }
        return image;
    }
}
