package org.myitcode.antifraud_web.service.internal;

import lombok.RequiredArgsConstructor;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.exception.BusinessException;
import org.myitcode.antifraud_web.repository.UserRepository;
import org.myitcode.antifraud_web.service.api.AuthService;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AdminAuthGuard {

    private final AuthService authService;
    private final UserRepository userRepository;

    public UserEntity requireAdmin(String authHeader) {
        UserEntity user = requireUser(authHeader);
        String role = user.getRole() == null ? "" : user.getRole().trim();
        if (!"ADMIN".equalsIgnoreCase(role)) {
            throw new BusinessException(BusinessException.FORBIDDEN, "无权限：仅管理员可执行该操作");
        }
        return user;
    }

    public UserEntity requireUser(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            throw new BusinessException(BusinessException.UNAUTHORIZED, "未登录（缺少 Authorization Bearer Token）");
        }
        String token = authHeader.substring(7);
        String username = authService.getUsernameFromToken(token);
        if (username == null || username.isBlank()) {
            throw new BusinessException(BusinessException.UNAUTHORIZED, "Token 无效或已过期");
        }
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new BusinessException(BusinessException.UNAUTHORIZED, "用户不存在或已被删除"));
    }
}
