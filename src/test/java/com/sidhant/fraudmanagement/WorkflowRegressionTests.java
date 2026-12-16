package com.sidhant.fraudmanagement;

import com.sidhant.fraudmanagement.dto.request.SecurityChallengeRequest;
import com.sidhant.fraudmanagement.entity.FraudAssessment;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.enums.UserRole;
import com.sidhant.fraudmanagement.exception.TransactionBlockedException;
import com.sidhant.fraudmanagement.exception.IdempotencyConflictException;
import com.sidhant.fraudmanagement.exception.TransactionFailedException;
import com.sidhant.fraudmanagement.repository.ActiveSessionRepository;
import com.sidhant.fraudmanagement.repository.FraudAssessmentRepository;
import com.sidhant.fraudmanagement.repository.TransactionRepository;
import com.sidhant.fraudmanagement.repository.UserRepository;
import com.sidhant.fraudmanagement.service.AdminMonitoringService;
import com.sidhant.fraudmanagement.service.JwtService;
import com.sidhant.fraudmanagement.service.FraudRiskService;
import com.sidhant.fraudmanagement.dto.request.PaymentRequest;
import com.sidhant.fraudmanagement.exception.PaginationRequiredException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.ArrayList;
import java.util.List;
import com.sidhant.fraudmanagement.service.TransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static com.sidhant.fraudmanagement.enums.TransactionStatus.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class WorkflowRegressionTests {
    @Autowired UserRepository users;
    @Autowired ActiveSessionRepository sessions;
    @Autowired TransactionRepository transactions;
    @Autowired FraudAssessmentRepository assessments;
    @Autowired TransactionService payments;
    @Autowired AdminMonitoringService admin;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired FraudRiskService risk;

    private User user;
    private final LocalDateTime now = LocalDateTime.now().withNano(0);

    @BeforeEach
    void setup() {
        user = users.save(new User("Workflow fixture", UUID.randomUUID() + "@example.invalid",
                "unused", "unused", UserRole.USER));
    }

    private int startSession(String id, LocalDateTime time) {
        return sessions.openSession(user.getId(), id, time,
                time.minus(JwtService.IDLE_TIMEOUT), time.minus(JwtService.TOKEN_LIFETIME));
    }

    @Test
    void idleSessionCanBeReplacedWithoutARequestFromTheOldBrowser() {
        assertEquals(1, startSession("first", now.minusMinutes(30)));
        assertEquals(0, startSession("too-early", now.minusSeconds(1)));
        assertEquals(1, startSession("replacement", now));
        assertEquals(0, sessions.touchActiveSession(user.getId(), "first", now, now.minusMinutes(30)));
        assertEquals(0, sessions.logout(user.getId(), "first", now));
        assertEquals(1, sessions.touchActiveSession(user.getId(), "replacement", now, now.minusMinutes(30)));
        assertEquals(0, startSession("duplicate", now));
    }

    @Test
    void recentlyActiveSessionDoesNotOutliveItsToken() {
        assertEquals(1, startSession("original", now.minusHours(1)));
        for (int minutes : new int[]{40, 20, 1}) {
            var at = now.minusMinutes(minutes);
            assertEquals(1, sessions.touchActiveSession(user.getId(), "original", at, at.minusMinutes(30)));
        }
        assertEquals(1, startSession("replacement", now));
    }

    @Test
    void decisionBoundariesAndPinPrecedenceStayConsistent() {
        assertEquals(SUCCESS, forPayment(174.99, true));
        assertEquals(SECURITY_CHALLENGE_REQUIRED, forPayment(175, true));
        assertEquals(SECURITY_CHALLENGE_REQUIRED, forPayment(199.99, true));
        assertEquals(FAILED, forPayment(175, false));
        assertEquals(BLOCKED, forPayment(200, false));
        assertEquals(BLOCKED, forPayment(200, true));
    }

    private FraudAssessment addPayment(TransactionStatus status, Double combined, int rules) {
        var tx = new Transaction();
        tx.setTransactionId("TXN-" + UUID.randomUUID());
        tx.setUser(user);
        tx.setAmount(BigDecimal.TEN);
        tx.setCreatedAt(now);
        tx.setStatus(status);
        transactions.save(tx);
        var assessment = new FraudAssessment();
        assessment.setTransaction(tx);
        assessment.setRiskScore(rules);
        assessment.setCombinedRisk(combined);
        assessment.setDecision(status.name());
        assessment.setSecurityChallengeRequired(status == SECURITY_CHALLENGE_REQUIRED);
        assessment.setCreatedAt(now);
        return assessments.saveAndFlush(assessment);
    }

    private SecurityChallengeRequest challenge(String answer) {
        user.setSecurityQuestion("Test question?");
        user.setSecurityAnswerHash(encoder.encode("fixture-answer"));
        var pending = addPayment(SECURITY_CHALLENGE_REQUIRED, 190.0, 160);
        var request = new SecurityChallengeRequest();
        request.setTransactionId(pending.getTransaction().getTransactionId());
        request.setAnswer(answer);
        return request;
    }

    @Test
    void pendingQuestionCanBeResumedOnceAndDisappearsAfterApproval() {
        var request = challenge("fixture-answer");
        var pending = payments.getMyTransactionPage(user.getId(), 0).transactions().getFirst();
        assertEquals("Test question?", pending.getSecurityQuestion());
        assertEquals(SUCCESS, payments.verifySecurityChallenge(user.getId(), request).getStatus());
        assertNull(payments.getMyTransactions(user.getId()).getFirst().getSecurityQuestion());
        assertThrows(TransactionFailedException.class, () -> payments.verifySecurityChallenge(user.getId(), request));
    }

    @Test
    void wrongAnswerUpdatesBothDecisionAndHistory() {
        var request = challenge("wrong");
        assertEquals(FAILED, payments.verifySecurityChallenge(user.getId(), request).getStatus());
        var tx = transactions.findByTransactionIdAndUserId(request.getTransactionId(), user.getId()).orElseThrow();
        assertEquals(FAILED, tx.getStatus());
        assertEquals("FAILED", assessments.findByTransaction_Id(tx.getId()).orElseThrow().getDecision());
    }

    @Test
    void lockedAccountCannotCompleteAPendingPayment() {
        var request = challenge("fixture-answer");
        user.setTransactionLockedUntil(now.plusMinutes(10));
        assertThrows(TransactionBlockedException.class, () -> payments.verifySecurityChallenge(user.getId(), request));
        assertEquals(SECURITY_CHALLENGE_REQUIRED, payments.getMyTransactions(user.getId()).getFirst().getStatus());
    }

    @Test
    void adminUsesCombinedRiskAndLeavesMissingScoresUnclassified() {
        long before = transactions.summarizeForAdmin(CHALLENGE_THRESHOLD).highRisk();
        addPayment(FAILED, 174.99, 160);
        addPayment(SUCCESS, 175.0, 125);
        addPayment(BLOCKED, 206.0, 150);
        addPayment(SUCCESS, null, 185);
        var page = admin.getTransactionPage(0, null, user.getEmail(), "DESC", "DESC", true);
        assertEquals(before + 2, page.summary().highRisk());
        assertEquals(206.0, page.transactions().getFirst().getCombinedRisk());
        assertNull(page.transactions().getLast().getCombinedRisk());
        assertEquals(CHALLENGE_THRESHOLD, page.summary().getChallengeThreshold());
        assertEquals(BLOCK_THRESHOLD, page.summary().getBlockThreshold());
    }

    @Test
    void sessionTouchIsThrottledButRevocationIsImmediate() {
        assertEquals(1, startSession("throttle", now.minusSeconds(2)));
        assertTrue(sessions.findActiveIdentity("throttle", user.getEmail()).isPresent());
        assertEquals(0, sessions.touchIfDue(user.getId(), "throttle", now, now.minusMinutes(30), now.minusSeconds(5)));
        assertEquals(1, sessions.touchIfDue(user.getId(), "throttle", now.plusSeconds(5),
                now.minusMinutes(29), now));
        assertEquals(1, sessions.logout(user.getId(), "throttle", now.plusSeconds(6)));
        assertTrue(sessions.findActiveIdentity("throttle", user.getEmail()).isEmpty());
    }

    @Test
    void cursorWalkMatchesOffsetOrderAcrossEverySortAndRejectsWrongScope() {
        for (int i = 0; i < 31; i++) addPayment(i % 3 == 0 ? FAILED : SUCCESS,
                i % 7 == 0 ? null : (double) (i % 5), i);
        for (String order : List.of("NONE", "ASC", "DESC")) {
            for (String date : List.of("DESC", "ASC")) {
                var a = admin.getTransactionPage(0, null, user.getEmail(), order, date, false, "");
                var b = admin.getTransactionPage(1, null, user.getEmail(), order, date, false, a.nextCursor());
                var old = admin.getTransactionPage(1, null, user.getEmail(), order, date, false);
                assertEquals(25, a.transactions().size());
                assertEquals(6, b.transactions().size());
                assertEquals(old.transactions().stream().map(tx -> tx.getTransactionId()).toList(),
                             b.transactions().stream().map(tx -> tx.getTransactionId()).toList());
                assertFalse(b.hasNext());
                assertThrows(ResponseStatusException.class,
                        () -> admin.getTransactionPage(1, BLOCKED, user.getEmail(), order, date, false, a.nextCursor()));
            }
        }
        var a = payments.getMyTransactionPage(user.getId(), 0, "");
        var b = payments.getMyTransactionPage(user.getId(), 1, a.nextCursor());
        assertEquals(6, b.transactions().size());
        var old = payments.getMyTransactionPage(user.getId(), 1);
        assertEquals(old.transactions().stream().map(tx -> tx.getTransactionId()).toList(),
                     b.transactions().stream().map(tx -> tx.getTransactionId()).toList());
        assertThrows(ResponseStatusException.class,
                () -> payments.getMyTransactionPage(user.getId() + 9000, 1, a.nextCursor()));
    }

    @Test
    void searchProjectionFollowsChallengeAndRuleChanges() {
        var request = challenge("fixture-answer");
        var pending = admin.getTransactionPage(0, SECURITY_CHALLENGE_REQUIRED, request.getTransactionId(), "NONE", "DESC", true);
        assertEquals(1, pending.transactions().size());
        var tx = transactions.findByTransactionIdAndUserId(request.getTransactionId(), user.getId()).orElseThrow();
        var assessment = assessments.findByTransaction_Id(tx.getId()).orElseThrow();
        jdbc.update("insert into fraud_rule_results(fraud_assessment_id,rule_code,risk_points) values (?, 'TEST_SEARCH_RULE', 5)", assessment.getId());
        assertEquals(1, admin.getTransactionPage(0, null, "test_search_rule", "NONE", "DESC", false).transactions().size());
        jdbc.update("delete from fraud_rule_results where fraud_assessment_id=? and rule_code='TEST_SEARCH_RULE'", assessment.getId());
        assertTrue(admin.getTransactionPage(0, null, "test_search_rule", "NONE", "DESC", false).transactions().isEmpty());
        assertEquals(SUCCESS, payments.verifySecurityChallenge(user.getId(), request).getStatus());
        transactions.flush();
        assertEquals(1, admin.getTransactionPage(0, SUCCESS, request.getTransactionId(), "NONE", "DESC", false).transactions().size());
        assertTrue(admin.getTransactionPage(0, SECURITY_CHALLENGE_REQUIRED, request.getTransactionId(), "NONE", "DESC", false).transactions().isEmpty());
    }

    @Test
    void databaseReplayReturnsSameTransactionAndConflictingPayloadIsRejected() {
        var assessment = addPayment(SUCCESS, 10.0, 10);
        var tx = assessment.getTransaction();
        tx.setIdempotencyKey(UUID.randomUUID());
        tx.setLatitude(28.0);
        tx.setLongitude(77.0);
        transactions.flush();
        long before = jdbc.queryForObject("select count(*) from transactions where user_id=?", Long.class, user.getId());

        var request = new PaymentRequest();
        request.setIdempotencyKey(tx.getIdempotencyKey());
        request.setAmount(tx.getAmount());
        request.setPin("unused");
        request.setLatitude(tx.getLatitude());
        request.setLongitude(tx.getLongitude());
        assertEquals(tx.getTransactionId(), payments.makePayment(user.getId(), request).getTransactionId());
        assertEquals(tx.getTransactionId(), payments.makePayment(user.getId(), request).getTransactionId());
        assertEquals(before, jdbc.queryForObject("select count(*) from transactions where user_id=?", Long.class, user.getId()));
        request.setAmount(BigDecimal.ONE);
        assertThrows(IdempotencyConflictException.class, () -> payments.makePayment(user.getId(), request));
    }

    @Test
    void expiredChallengePersistsFailureAndAdminProjection() {
        var request = challenge("fixture-answer");
        var tx = transactions.findByTransactionIdAndUserId(request.getTransactionId(), user.getId()).orElseThrow();
        tx.setCreatedAt(now.minusMinutes(2));
        transactions.flush();
        var response = payments.getPaymentStatus(user.getId(), request.getTransactionId());
        assertEquals(FAILED, response.getStatus());
        assertTrue(response.isChallengeExpired());
        assertTrue(payments.verifySecurityChallenge(user.getId(), request).isChallengeExpired());
        transactions.flush();
        assertTrue(jdbc.queryForObject("select challenge_expired from transactions where id=?", Boolean.class, tx.getId()));
        assertEquals("FAILED", assessments.findByTransaction_Id(tx.getId()).orElseThrow().getDecision());
        var visible = admin.getTransactionPage(0, FAILED, tx.getTransactionId(), "NONE", "DESC", false);
        assertEquals(1, visible.transactions().size());
        assertTrue(visible.transactions().getFirst().isChallengeExpired());
    }

    @Test
    void databaseEnforcesOnePaymentKeyPerUser() {
        var key = UUID.randomUUID();
        var tx = addPayment(SUCCESS, 10.0, 10).getTransaction();
        tx.setIdempotencyKey(key);
        transactions.flush();
        // The same UUID is legal for a different user but not a second record for this user.
        var secondUser = users.saveAndFlush(new User("Other fixture", UUID.randomUUID() + "@example.invalid",
                "unused", "unused", UserRole.USER));
        jdbc.update("insert into transactions(transaction_id,user_id,amount,status,created_at,idempotency_key) values(?,?,1,'SUCCESS',?,?)",
                "TXN-" + UUID.randomUUID(), secondUser.getId(), now, key);
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("insert into transactions(transaction_id,user_id,amount,status,created_at,idempotency_key) values(?,?,1,'SUCCESS',?,?)",
                        "TXN-" + UUID.randomUUID(), user.getId(), now, key));
    }

    @Test
    void databaseRuleRevisionInvalidatesCachedRules() {
        jdbc.update("""
                insert into frm_rules(rule_code,threshold,risk_points,enabled)
                values('HIGH_TRANSACTION_AMOUNT',1,17,true)
                on conflict(rule_code) do update set threshold=1,risk_points=17,enabled=true
                """);
        var request = new PaymentRequest();
        request.setAmount(BigDecimal.TEN);
        assertEquals(17, risk.evaluate(user.getId(), request, true, List.of(), now).amount());
        jdbc.update("update frm_rules set risk_points=29 where rule_code='HIGH_TRANSACTION_AMOUNT'");
        assertEquals(29, risk.evaluate(user.getId(), request, true, List.of(), now).amount());
        jdbc.update("update frm_rules set enabled=false where rule_code='HIGH_TRANSACTION_AMOUNT'");
        assertEquals(0, risk.evaluate(user.getId(), request, true, List.of(), now).amount());
    }
}
