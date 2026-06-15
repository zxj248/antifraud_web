package org.myitcode.antifraud_web.service.internal;

import java.util.Locale;

/**
 * 将请求中的用户角色（中文/英文）映射为 {@code risk_strategy_config.user_type} 键。
 */
public final class RiskStrategyUserTypeResolver {

    private RiskStrategyUserTypeResolver() {
    }

    public static String resolve(String userRole) {
        if (userRole == null || userRole.isBlank()) {
            return "DEFAULT";
        }
        String raw = userRole.trim();
        String u = raw.toUpperCase(Locale.ROOT);
        String lower = raw.toLowerCase(Locale.ROOT);

        if (contains(raw, "老人", "长者", "离退休", "老年") || "ELDERLY".equals(u) || "OLD".equals(lower)) {
            return "ELDERLY";
        }
        if (contains(raw, "学生", "大学生", "未成年") || "STUDENT".equals(u) || "STUDENTS".equals(u)) {
            return "STUDENT";
        }
        if (contains(raw, "财会", "会计", "出纳", "财务", "审计")
                || "FINANCE".equals(u) || "ACCOUNTANT".equals(u) || "FINANCIAL".equals(lower)) {
            return "FINANCE";
        }
        return u.replace(' ', '_').replace('-', '_');
    }

    private static boolean contains(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) {
                return true;
            }
        }
        return false;
    }
}
