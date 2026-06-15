package org.myitcode.antifraud_web.service.internal;

import org.springframework.stereotype.Component;

/**
 * Converts a normalized risk score plus strategy thresholds into a stable action.
 */
@Component
public class RiskDecisionEngine {

    public Decision decide(double dynamicScore, double alertThreshold, double blockThreshold) {
        if (dynamicScore >= blockThreshold) {
            return new Decision("BLOCK", "BLOCK", true, true, "高风险行为，操作已被阻断");
        }
        if (dynamicScore >= alertThreshold) {
            return new Decision("HIGH", "ALERT", false, true, "检测到可疑行为，请注意核实");
        }
        return new Decision("SAFE", "ALLOW", false, false, null);
    }

    public record Decision(
            String riskLevel,
            String nextAction,
            boolean highRisk,
            boolean mediumRisk,
            String dispositionText
    ) {
    }
}
