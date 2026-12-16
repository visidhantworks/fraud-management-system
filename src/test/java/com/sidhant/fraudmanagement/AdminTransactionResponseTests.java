package com.sidhant.fraudmanagement;

import com.sidhant.fraudmanagement.dto.response.AdminTransactionResponse;
import com.sidhant.fraudmanagement.entity.FraudAssessment;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.enums.UserRole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class AdminTransactionResponseTests {

    private static Transaction transaction() {
        var transaction = new Transaction();
        transaction.setTransactionId("TXN-fixture");
        transaction.setUser(new User("Fixture", "fixture@example.invalid", null, null, UserRole.USER));
        transaction.setAmount(BigDecimal.TEN);
        transaction.setStatus(TransactionStatus.FAILED);
        transaction.setChallengeExpired(true);
        return transaction;
    }

    @Test
    void missingAssessmentLeavesRiskFieldsUnavailable() {
        var response = new AdminTransactionResponse(transaction(), null, null);
        assertEquals("TXN-fixture", response.getTransactionId());
        assertEquals(TransactionStatus.FAILED, response.getStatus());
        assertTrue(response.isChallengeExpired());
        assertEquals(BigDecimal.TEN, response.getAmount());
        assertNull(response.getCombinedRisk());
        assertNull(response.getBehaviorCategory());
        assertNull(response.getRiskScore());
    }

    @Test
    void assessmentValuesAndTriggeredRulesArePreserved() {
        var assessment = new FraudAssessment();
        assessment.setRiskScore(100);
        assessment.setSpringRiskScore(100.0);
        assessment.setPythonBehavioralRisk(80.0);
        assessment.setCombinedRisk(180.0);
        assessment.setTransactionCount(5);
        assessment.setBehaviorCategory("HIGHLY_ABNORMAL");
        var response = new AdminTransactionResponse(transaction(), assessment, "UNUSUAL_LOCATION");
        assertEquals(100, response.getRiskScore());
        assertEquals(100.0, response.getSpringRiskScore());
        assertEquals(80.0, response.getPythonBehavioralRisk());
        assertEquals(180.0, response.getCombinedRisk());
        assertEquals(5, response.getTransactionCount());
        assertEquals("HIGHLY_ABNORMAL", response.getBehaviorCategory());
        assertEquals("UNUSUAL_LOCATION", response.getTriggeredRules());
    }
}
