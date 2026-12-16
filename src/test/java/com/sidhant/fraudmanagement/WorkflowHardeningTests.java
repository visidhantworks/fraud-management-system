package com.sidhant.fraudmanagement;

import com.sidhant.fraudmanagement.dto.request.PaymentRequest;
import com.sidhant.fraudmanagement.dto.request.PythonFraudAnalysisRequest;
import com.sidhant.fraudmanagement.dto.request.PythonTransactionData;
import com.sidhant.fraudmanagement.dto.request.SecurityChallengeRequest;
import com.sidhant.fraudmanagement.dto.response.PythonFraudAnalysisResponse;
import com.sidhant.fraudmanagement.entity.FraudAssessment;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.enums.UserRole;
import com.sidhant.fraudmanagement.exception.FraudAnalysisUnavailableException;
import com.sidhant.fraudmanagement.exception.IdempotencyConflictException;
import com.sidhant.fraudmanagement.exception.InvalidPinException;
import com.sidhant.fraudmanagement.exception.TransactionBlockedException;
import com.sidhant.fraudmanagement.exception.TransactionFailedException;
import com.sidhant.fraudmanagement.repository.*;
import com.sidhant.fraudmanagement.service.*;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.sidhant.fraudmanagement.enums.TransactionStatus.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class WorkflowHardeningTests {
    private static final Long USER_ID = 42L;

    private static PaymentRequest validPayment() {
        var request = new PaymentRequest();
        request.setIdempotencyKey(UUID.randomUUID());
        request.setAmount(new BigDecimal("100.25"));
        request.setPin("1234");
        request.setLatitude(28.0);
        request.setLongitude(77.0);
        return request;
    }

    @Test
    void apiValidationRequiresKeyCoordinatesAndDatabaseSafeAmount() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var request = validPayment();
            assertTrue(validator.validate(request).isEmpty());

            request.setLatitude(null);
            assertTrue(validator.validate(request).stream().anyMatch(v -> v.getPropertyPath().toString().equals("latitude")));
            request.setLatitude(90.001);
            assertFalse(validator.validate(request).isEmpty());
            request.setLatitude(Double.NaN);
            assertFalse(validator.validate(request).isEmpty());
            request.setLatitude(90.0);
            request.setLongitude(Double.POSITIVE_INFINITY);
            assertFalse(validator.validate(request).isEmpty());
            request.setLongitude(-180.0);
            assertTrue(validator.validate(request).isEmpty());
            request.setIdempotencyKey(null);
            assertFalse(validator.validate(request).isEmpty());
            request.setIdempotencyKey(UUID.randomUUID());
            request.setAmount(new BigDecimal("1.001"));
            assertFalse(validator.validate(request).isEmpty());
            request.setAmount(new BigDecimal("10000000000000"));
            assertFalse(validator.validate(request).isEmpty());
        }
    }

    @Test
    void serviceRejectsMissingLocationBeforeReadsOrAnalysis() {
        var fixture = new Fixture();
        fixture.request.setLongitude(null);
        assertThrows(ResponseStatusException.class, () -> fixture.service.makePayment(USER_ID, fixture.request));
        verifyNoInteractions(fixture.users, fixture.analyzer, fixture.transactions);
    }

    @Test
    void missingKeyIsRejectedBeforeReadsOrAnalysis() {
        var fixture = new Fixture();
        fixture.request.setIdempotencyKey(null);
        assertThrows(ResponseStatusException.class, () -> fixture.service.makePayment(USER_ID, fixture.request));
        verifyNoInteractions(fixture.users, fixture.analyzer, fixture.transactions);
    }

    @Test
    void replayTreatsSignedZeroAsSameCoordinateButRejectsAnyChangedCoordinate() {
        var fixture = new Fixture();
        fixture.request.setLongitude(-0.0);
        var existing = fixture.existing(SUCCESS, fixture.now());
        fixture.stubReplay(existing);
        fixture.request.setLongitude(0.0);
        assertEquals(existing.getTransactionId(), fixture.service.makePayment(USER_ID, fixture.request).getTransactionId());
        fixture.request.setLongitude(Math.nextUp(0.0));
        assertThrows(IdempotencyConflictException.class, () -> fixture.service.makePayment(USER_ID, fixture.request));
        verifyNoInteractions(fixture.analyzer, fixture.risk);
        verify(fixture.transactions, never()).save(any());
    }

    @Test
    void sameKeyReplaysExistingDecisionWithoutRescoringOrWriting() {
        var fixture = new Fixture();
        var existing = fixture.existing(SUCCESS, LocalDateTime.now());
        fixture.stubReplay(existing);
        var result = fixture.service.makePayment(USER_ID, fixture.request);
        assertEquals(existing.getTransactionId(), result.getTransactionId());
        assertEquals(SUCCESS, result.getStatus());
        verifyNoInteractions(fixture.analyzer, fixture.risk, fixture.encoder);
        verify(fixture.transactions, never()).save(any());
        verify(fixture.assessments, never()).save(any());
    }

    @Test
    void reusedKeyWithDifferentAmountOrCoordinatesConflicts() {
        var fixture = new Fixture();
        var existing = fixture.existing(SUCCESS, LocalDateTime.now());
        fixture.stubReplay(existing);
        fixture.request.setAmount(BigDecimal.ONE);
        assertThrows(IdempotencyConflictException.class, () -> fixture.service.makePayment(USER_ID, fixture.request));
        fixture.request.setAmount(existing.getAmount());
        fixture.request.setLatitude(29.0);
        assertThrows(IdempotencyConflictException.class, () -> fixture.service.makePayment(USER_ID, fixture.request));
        verifyNoInteractions(fixture.analyzer, fixture.risk);
        verify(fixture.transactions, never()).save(any());
    }

    @Test
    void concurrentRetryRechecksKeyInsideUserLockBeforeWriting() {
        var fixture = new Fixture();
        var existing = fixture.existing(SUCCESS, LocalDateTime.now());
        // The first lookup misses; another writer commits before this request acquires the lock.
        when(fixture.transactions.existsByUserIdAndIdempotencyKey(USER_ID, fixture.request.getIdempotencyKey())).thenReturn(false);
        when(fixture.transactions.findByUserIdAndIdempotencyKey(USER_ID, fixture.request.getIdempotencyKey())).thenReturn(Optional.of(existing));
        when(fixture.assessments.findByTransaction_Id(existing.getId())).thenReturn(Optional.of(fixture.assessment));
        when(fixture.analyzer.analyze(any())).thenReturn(new PythonFraudAnalysisResponse());
        assertEquals(existing.getTransactionId(), fixture.service.makePayment(USER_ID, fixture.request).getTransactionId());
        verify(fixture.analyzer).analyze(any());
        var order = inOrder(fixture.users, fixture.transactions);
        order.verify(fixture.users).findByIdForUpdate(USER_ID);
        order.verify(fixture.transactions).findByUserIdAndIdempotencyKey(USER_ID, fixture.request.getIdempotencyKey());
        verify(fixture.transactions, never()).save(any());
        verifyNoInteractions(fixture.risk);
    }

    @Test
    void failedPinReplayRemainsFailedWithoutNewAttempt() {
        var fixture = new Fixture();
        fixture.stubReplay(fixture.existing(FAILED, LocalDateTime.now()));
        assertThrows(InvalidPinException.class, () -> fixture.service.makePayment(USER_ID, fixture.request));
        verifyNoInteractions(fixture.analyzer, fixture.encoder);
        verify(fixture.transactions, never()).save(any());
    }

    @Test
    void paymentWorkflowHonorsDecisionThresholdsAndCreatesTwoMinuteChallenge() {
        for (int points : List.of(174, 175, 199, 200)) {
            var fixture = new Fixture();
            when(fixture.encoder.matches("1234", "pin-hash")).thenReturn(true);
            var analysis = new PythonFraudAnalysisResponse();
            analysis.setBehavioralRisk(0.0);
            when(fixture.analyzer.analyze(any())).thenReturn(analysis);
            when(fixture.risk.evaluate(eq(USER_ID), same(fixture.request), eq(true), anyList(), any()))
                    .thenReturn(new FraudRiskService.RiskScores(points, 0, 0, 0));
            var stored = org.mockito.ArgumentCaptor.forClass(Transaction.class);
            var audit = org.mockito.ArgumentCaptor.forClass(FraudAssessment.class);
            if (points == 200) {
                var blocked = assertThrows(TransactionBlockedException.class,
                        () -> fixture.service.makePayment(USER_ID, fixture.request));
                assertNotNull(blocked.getTransactionId());
                assertEquals(fixture.now().plusMinutes(20), fixture.user.getTransactionLockedUntil());
                verify(fixture.sessions).closeSession(eq(USER_ID), any());
            } else {
                var response = fixture.service.makePayment(USER_ID, fixture.request);
                assertEquals(points < 175 ? SUCCESS : SECURITY_CHALLENGE_REQUIRED, response.getStatus());
                if (points >= 175) {
                    assertEquals(120_000L, response.getChallengeRemainingMillis());
                    assertNotNull(response.getSecurityQuestion());
                } else assertNull(response.getChallengeExpiresAt());
            }
            verify(fixture.transactions).save(stored.capture());
            verify(fixture.assessments).save(audit.capture());
            assertEquals(fixture.request.getIdempotencyKey(), stored.getValue().getIdempotencyKey());
            assertEquals(stored.getValue().getStatus().name(), audit.getValue().getDecision());
            assertEquals((double) points, audit.getValue().getCombinedRisk());
        }
    }

    @Test
    void wrongAnswerBeforeDeadlineFailsWithoutExpiryFlag() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now().minusSeconds(30));
        fixture.stubChallenge(tx);
        var response = fixture.service.verifySecurityChallenge(USER_ID, fixture.challenge(tx));
        assertEquals(FAILED, response.getStatus());
        assertFalse(response.isChallengeExpired());
        assertFalse(fixture.assessment.isSecurityChallengePassed());
    }

    @Test
    void lockedAccountAndUnownedPaymentCannotBypassChallenge() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now());
        fixture.stubChallenge(tx);
        fixture.user.setTransactionLockedUntil(fixture.now().plusMinutes(20));
        assertThrows(TransactionBlockedException.class,
                () -> fixture.service.verifySecurityChallenge(USER_ID, fixture.challenge(tx)));
        assertEquals(SECURITY_CHALLENGE_REQUIRED, tx.getStatus());
        verifyNoInteractions(fixture.encoder);
        assertThrows(TransactionFailedException.class,
                () -> fixture.service.getPaymentStatus(USER_ID, "TXN-unowned"));
    }

    @Test
    void expiredChallengeIsRejectedEvenWithCorrectAnswerAndRemainsFailed() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now().minusMinutes(2));
        fixture.stubChallenge(tx);
        var response = fixture.service.verifySecurityChallenge(USER_ID, fixture.challenge(tx));
        assertEquals(FAILED, response.getStatus());
        assertTrue(response.isChallengeExpired());
        assertTrue(response.getMessage().contains("Payment cancelled"));
        assertTrue(tx.isChallengeExpired());
        assertEquals("FAILED", fixture.assessment.getDecision());
        assertFalse(fixture.assessment.isSecurityChallengePassed());
        assertNull(response.getSecurityQuestion());
        verifyNoInteractions(fixture.encoder);
        verify(fixture.cache).invalidateAfterCommit();
        assertTrue(fixture.service.verifySecurityChallenge(USER_ID, fixture.challenge(tx)).isChallengeExpired());
    }

    @Test
    void unexpiredChallengeCanStillBeApproved() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now().minusSeconds(119));
        fixture.stubChallenge(tx);
        when(fixture.encoder.matches("answer", "test-answer-hash")).thenReturn(true);
        var response = fixture.service.verifySecurityChallenge(USER_ID, fixture.challenge(tx));
        assertEquals(SUCCESS, response.getStatus());
        assertFalse(response.isChallengeExpired());
        assertTrue(fixture.assessment.isSecurityChallengePassed());
        assertEquals("SUCCESS", fixture.assessment.getDecision());
    }

    @Test
    void correctAnswerFinishingAtDeadlineCannotApprovePayment() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now().minusSeconds(119));
        fixture.stubChallenge(tx);
        when(fixture.encoder.matches("answer", "test-answer-hash")).thenAnswer(ignored -> {
            fixture.clock.advance(Duration.ofSeconds(1));
            return true;
        });
        var response = fixture.service.verifySecurityChallenge(USER_ID, fixture.challenge(tx));
        assertEquals(FAILED, response.getStatus());
        assertTrue(response.isChallengeExpired());
        assertEquals("FAILED", fixture.assessment.getDecision());
        assertFalse(fixture.assessment.isSecurityChallengePassed());
    }

    @Test
    void missingChallengeCreationTimestampFailsClosedInsteadOfThrowingNullPointer() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, null);
        fixture.stubChallenge(tx);

        var failure = assertThrows(TransactionFailedException.class,
                () -> fixture.service.verifySecurityChallenge(USER_ID, fixture.challenge(tx)));
        assertEquals("Transaction creation timestamp is missing.", failure.getMessage());
        assertEquals(SECURITY_CHALLENGE_REQUIRED, tx.getStatus());
        verifyNoInteractions(fixture.encoder);
        assertThrows(TransactionFailedException.class,
                () -> fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId()));
    }

    @Test
    void statusReadEnforcesExactDeadlineAndReturnsStableCancellation() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now());
        fixture.stubChallenge(tx);
        var initial = fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId());
        assertEquals(120_000L, initial.getChallengeRemainingMillis());
        assertEquals(fixture.clock.instant().plusSeconds(120), initial.getChallengeExpiresAt());
        fixture.clock.advance(Duration.ofMillis(119_999));
        var almost = fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId());
        assertEquals(SECURITY_CHALLENGE_REQUIRED, almost.getStatus());
        assertEquals(1L, almost.getChallengeRemainingMillis());
        fixture.clock.advance(Duration.ofMillis(1));
        var expired = fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId());
        assertEquals(FAILED, expired.getStatus());
        assertTrue(expired.isChallengeExpired());
        assertNull(expired.getSecurityQuestion());
        assertEquals("FAILED", fixture.assessment.getDecision());
        assertTrue(fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId()).isChallengeExpired());
        verifyNoInteractions(fixture.encoder);
    }

    @Test
    void challengeCountdownUsesElapsedTimeAcrossDaylightSavingSpringForward() {
        var fixture = new Fixture();
        fixture.clock.set(Instant.parse("2026-03-29T00:59:30Z"), ZoneId.of("Europe/Berlin"));
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now());
        fixture.stubChallenge(tx);

        var initial = fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId());
        assertEquals(Instant.parse("2026-03-29T01:01:30Z"), initial.getChallengeExpiresAt());
        assertEquals(120_000L, initial.getChallengeRemainingMillis());

        fixture.clock.advance(Duration.ofMinutes(1));
        var afterClockChange = fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId());
        assertEquals(SECURITY_CHALLENGE_REQUIRED, afterClockChange.getStatus());
        assertEquals(60_000L, afterClockChange.getChallengeRemainingMillis());

        fixture.clock.advance(Duration.ofMinutes(1));
        var expired = fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId());
        assertEquals(FAILED, expired.getStatus());
        assertTrue(expired.isChallengeExpired());
    }

    @Test
    void statusReadNeverChangesAlreadyApprovedPayment() {
        var fixture = new Fixture();
        var tx = fixture.existing(SUCCESS, fixture.now().minusMinutes(10));
        fixture.stubChallenge(tx);
        var response = fixture.service.getPaymentStatus(USER_ID, tx.getTransactionId());
        assertEquals(SUCCESS, response.getStatus());
        assertFalse(response.isChallengeExpired());
        verify(fixture.cache, never()).invalidateAfterCommit();
    }

    @Test
    void abandonedChallengeExpiresInScheduledCleanup() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now().minusSeconds(121));
        fixture.stubChallenge(tx);
        var candidate = mock(TransactionRepository.ExpiryCandidate.class);
        when(candidate.getUserId()).thenReturn(USER_ID);
        when(candidate.getTransactionId()).thenReturn(tx.getTransactionId());
        when(fixture.transactions.findExpiryCandidates(eq(SECURITY_CHALLENGE_REQUIRED), any(), any()))
                .thenReturn(List.of(candidate));
        fixture.service.expireAbandonedChallenges();
        verify(fixture.transactions).findExpiryCandidates(eq(SECURITY_CHALLENGE_REQUIRED),
                eq(fixture.now().minusMinutes(2)), any());
        assertEquals(FAILED, tx.getStatus());
        assertTrue(tx.isChallengeExpired());
        assertEquals("FAILED", fixture.assessment.getDecision());
        verify(fixture.cache).invalidateAfterCommit();
        verify(fixture.manager).commit(any());
    }

    @Test
    void expiredChallengeReplayIsNotMisreportedAsInvalidPin() {
        var fixture = new Fixture();
        var tx = fixture.existing(SECURITY_CHALLENGE_REQUIRED, fixture.now().minusSeconds(121));
        fixture.assessment.setSecurityChallengeRequired(true);
        fixture.stubReplay(tx);
        var response = fixture.service.makePayment(USER_ID, fixture.request);
        assertEquals(FAILED, response.getStatus());
        assertTrue(response.isChallengeExpired());
        assertNotNull(response.getMessage());
        verifyNoInteractions(fixture.analyzer, fixture.encoder);
    }

    private static final String VALID_ANALYSIS = """
        {"average_amount":0,"maximum_amount":0,"minimum_amount":0,
         "transaction_count":0,"successful_transactions":0,"failed_transactions":0,
         "failed_transaction_ratio":0,"amount_deviation_percentage":0,
         "amount_behavior_risk":0,"failure_behavior_risk":0,"frequency_behavior_risk":0,
         "location_behavior_risk":0,"behavioral_risk":0,"behavior_category":"NORMAL"}
        """;

    private static PythonFraudAnalysisRequest emptyHistory() {
        return new PythonFraudAnalysisRequest(USER_ID,
                new PythonTransactionData(BigDecimal.TEN, "SUCCESS", 28.0, 77.0, LocalDateTime.now()), List.of());
    }

    @Test
    void validZeroRiskResponseAcceptedButMissingNullAndOutOfRangeRejected() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var service = new PythonFraudAnalysisService(builder, "http://analyzer.example");
        server.expect(requestTo("http://analyzer.example/analyze")).andRespond(withSuccess(VALID_ANALYSIS, MediaType.APPLICATION_JSON));
        assertEquals(0.0, service.analyze(emptyHistory()).getBehavioralRisk());
        server.verify();
        for (String body : List.of("{}", VALID_ANALYSIS.replace("\"behavioral_risk\":0,", ""),
                VALID_ANALYSIS.replace("\"behavioral_risk\":0", "\"behavioral_risk\":null"),
                VALID_ANALYSIS.replace("\"behavioral_risk\":0", "\"behavioral_risk\":101"),
                VALID_ANALYSIS.replace("\"behavioral_risk\":0", "\"behavioral_risk\":\"NaN\""),
                VALID_ANALYSIS.replace("\"transaction_count\":0", "\"transaction_count\":1"),
                VALID_ANALYSIS.replace("\"behavior_category\":\"NORMAL\"", "\"behavior_category\":\"UNKNOWN\""))) {
            server.reset();
            server.expect(requestTo("http://analyzer.example/analyze")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
            assertThrows(FraudAnalysisUnavailableException.class, () -> service.analyze(emptyHistory()), body);
            server.verify();
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-16T12:00:00Z");
        private ZoneId zone = ZoneOffset.UTC;
        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
        void advance(Duration duration) { now = now.plus(duration); }
        void set(Instant instant, ZoneId timeZone) {
            now = instant;
            zone = timeZone;
        }
    }

    private static class Fixture {
        final UserRepository users = mock(UserRepository.class);
        final TransactionRepository transactions = mock(TransactionRepository.class);
        final FraudAssessmentRepository assessments = mock(FraudAssessmentRepository.class);
        final FraudRiskService risk = mock(FraudRiskService.class);
        final PythonFraudAnalysisService analyzer = mock(PythonFraudAnalysisService.class);
        final PasswordEncoder encoder = mock(PasswordEncoder.class);
        final ActiveSessionRepository sessions = mock(ActiveSessionRepository.class);
        final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        final AdminSummaryCache cache = mock(AdminSummaryCache.class);
        final User user = new User("Fixture", "fixture@example.invalid", "password-hash", "pin-hash", UserRole.USER);
        final PaymentRequest request = validPayment();
        final FraudAssessment assessment = new FraudAssessment();
        final MutableClock clock = new MutableClock();
        final TransactionService service = new TransactionService(users, transactions, encoder, risk, assessments,
                mock(FraudRuleResultRepository.class), sessions, analyzer, manager, cache, clock);

        Fixture() {
            ReflectionTestUtils.setField(user, "id", USER_ID);
            user.setSecurityQuestion("Test question?");
            user.setSecurityAnswerHash("test-answer-hash");
            when(users.findById(USER_ID)).thenReturn(Optional.of(user));
            when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
            when(manager.getTransaction(any())).thenAnswer(ignored -> new SimpleTransactionStatus());
            when(transactions.findTop20ByUserIdOrderByCreatedAtDescIdDesc(USER_ID)).thenReturn(List.of());
        }

        LocalDateTime now() { return LocalDateTime.now(clock); }

        Transaction existing(TransactionStatus status, LocalDateTime createdAt) {
            var tx = new Transaction();
            ReflectionTestUtils.setField(tx, "id", 1L);
            tx.setUser(user);
            tx.setTransactionId("TXN-FIXTURE");
            tx.setIdempotencyKey(request.getIdempotencyKey());
            tx.setAmount(request.getAmount());
            tx.setLatitude(request.getLatitude());
            tx.setLongitude(request.getLongitude());
            tx.setStatus(status);
            tx.setCreatedAt(createdAt);
            assessment.setTransaction(tx);
            assessment.setDecision(status.name());
            return tx;
        }

        void stubReplay(Transaction tx) {
            when(transactions.existsByUserIdAndIdempotencyKey(USER_ID, request.getIdempotencyKey())).thenReturn(true);
            when(transactions.findByUserIdAndIdempotencyKey(USER_ID, request.getIdempotencyKey())).thenReturn(Optional.of(tx));
            when(assessments.findByTransaction_Id(tx.getId())).thenReturn(Optional.of(assessment));
        }

        void stubChallenge(Transaction tx) {
            assessment.setSecurityChallengeRequired(true);
            when(transactions.findByTransactionIdAndUserId(tx.getTransactionId(), USER_ID)).thenReturn(Optional.of(tx));
            when(assessments.findByTransaction_Id(tx.getId())).thenReturn(Optional.of(assessment));
        }

        SecurityChallengeRequest challenge(Transaction tx) {
            var request = new SecurityChallengeRequest();
            request.setAnswer("answer");
            request.setTransactionId(tx.getTransactionId());
            return request;
        }
    }
}
