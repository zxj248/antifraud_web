package org.myitcode.antifraud_web.service.api;

/**
 * 监护人联动服务接口。
 * <ul>
 *   <li>{@code dev} / {@code default}：{@link org.myitcode.antifraud_web.service.impl.MockGuardianServiceImpl} 模拟成功。</li>
 *   <li>{@code prod}：{@link org.myitcode.antifraud_web.service.impl.LocalGuardianServiceImpl} 查库 {@code guardian_phone} 并写审计日志；有号码返回 true（未接短信网关）。</li>
 * </ul>
 */
public interface GuardianService {

    /**
     * 触发监护人侧通报（当前实现为本地审计；可后续替换为短信网关）。
     *
     * @param userId      业务用户 ID（非匿名）
     * @param riskLevel   风险等级（如 HIGH、BLOCK）
     * @param suggestion  建议措施/证据简述
     * @return prod：用户存在且已填监护人手机号为 true；否则 false。dev：模拟 true。
     */
    boolean triggerAlert(String userId, String riskLevel, String suggestion);
}