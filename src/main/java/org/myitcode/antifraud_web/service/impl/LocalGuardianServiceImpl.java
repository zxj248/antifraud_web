package org.myitcode.antifraud_web.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.entity.UserEntity;
import org.myitcode.antifraud_web.repository.UserProfileRepository;
import org.myitcode.antifraud_web.service.api.GuardianService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 生产环境监护人通报：不依赖外置「后端 B」，在本服务内查 {@code users.guardian_phone} 并写审计日志。
 * 未接短信网关时，{@code true} 表示「档案中有监护人号码且已落日志」；无号码则 {@code false}。
 */
@Slf4j
@Service
@Profile("prod")
@RequiredArgsConstructor
public class LocalGuardianServiceImpl implements GuardianService {

    private final UserProfileRepository userProfileRepository;

    @Override
    public boolean triggerAlert(String userId, String riskLevel, String suggestion) {
        if (userId == null || userId.isBlank() || "ANONYMOUS".equalsIgnoreCase(userId.trim())) {
            log.warn("[监护人通报] 跳过：userId 为空或匿名");
            return false;
        }
        String uid = userId.trim();
        Optional<UserEntity> opt = userProfileRepository.findByUserId(uid);
        if (opt.isEmpty()) {
            log.warn("[监护人通报] 跳过：未找到用户 userId={}", uid);
            return false;
        }
        UserEntity user = opt.get();
        String phone = user.getGuardianPhone();
        if (phone == null || phone.isBlank()) {
            log.warn("[监护人通报] 未送达：用户未绑定监护人手机号 userId={} username={}", uid, user.getUsername());
            return false;
        }
        String masked = maskPhone(phone.trim());
        String preview = suggestion == null ? "" : suggestion.replace('\r', ' ').replace('\n', ' ').trim();
        if (preview.length() > 200) {
            preview = preview.substring(0, 200) + "…";
        }
        log.warn("[监护人通报] 本地已记录（未发短信，可后续接短信网关）| userId={} | risk={} | guardianPhone={} | reasonPreview={}",
                uid, riskLevel, masked, preview);
        return true;
    }

    private static String maskPhone(String digits) {
        String d = digits.replaceAll("\\s+", "");
        if (d.length() <= 7) {
            return "***";
        }
        return d.substring(0, 3) + "****" + d.substring(d.length() - 4);
    }
}
