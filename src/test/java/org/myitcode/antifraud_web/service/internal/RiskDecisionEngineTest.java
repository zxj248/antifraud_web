package org.myitcode.antifraud_web.service.internal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiskDecisionEngineTest {

    private final RiskDecisionEngine engine = new RiskDecisionEngine();

    @Test
    void decideReturnsSafeBelowAlertThreshold() {
        RiskDecisionEngine.Decision decision = engine.decide(0.37, 0.38, 0.62);

        assertEquals("SAFE", decision.riskLevel());
        assertEquals("ALLOW", decision.nextAction());
        assertFalse(decision.mediumRisk());
        assertFalse(decision.highRisk());
    }

    @Test
    void decideReturnsAlertAtAlertThreshold() {
        RiskDecisionEngine.Decision decision = engine.decide(0.38, 0.38, 0.62);

        assertEquals("HIGH", decision.riskLevel());
        assertEquals("ALERT", decision.nextAction());
        assertTrue(decision.mediumRisk());
        assertFalse(decision.highRisk());
    }

    @Test
    void decideReturnsBlockAtBlockThreshold() {
        RiskDecisionEngine.Decision decision = engine.decide(0.62, 0.38, 0.62);

        assertEquals("BLOCK", decision.riskLevel());
        assertEquals("BLOCK", decision.nextAction());
        assertTrue(decision.mediumRisk());
        assertTrue(decision.highRisk());
    }
}
