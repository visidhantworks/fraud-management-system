package com.sidhant.fraudmanagement;

import com.sidhant.fraudmanagement.dto.request.PaymentRequest;
import com.sidhant.fraudmanagement.dto.response.PythonFraudAnalysisResponse;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.enums.UserRole;
import com.sidhant.fraudmanagement.exception.FraudAnalysisUnavailableException;
import com.sidhant.fraudmanagement.exception.InvalidPinException;
import com.sidhant.fraudmanagement.repository.ActiveSessionRepository;
import com.sidhant.fraudmanagement.repository.FraudAssessmentRepository;
import com.sidhant.fraudmanagement.repository.FraudRuleResultRepository;
import com.sidhant.fraudmanagement.repository.TransactionRepository;
import com.sidhant.fraudmanagement.repository.UserRepository;
import com.sidhant.fraudmanagement.security.AuthenticatedUser;
import com.sidhant.fraudmanagement.security.JwtAuthenticationFilter;
import com.sidhant.fraudmanagement.service.FraudRiskService;
import com.sidhant.fraudmanagement.service.JwtService;
import com.sidhant.fraudmanagement.service.PythonFraudAnalysisService;
import com.sidhant.fraudmanagement.service.TransactionService;
import com.sidhant.fraudmanagement.service.AdminSummaryCache;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PerformanceRegressionTests {

    private static final User DEMO_USER = new User("Fixture", "fixture@example.invalid",
            "test-password-hash", "test-pin-hash", UserRole.USER);
    private static final Long USER_ID = 42L;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recentlyTouchedSessionRequiresOnlyOneReadAndNoWrite() throws Exception {
        var sessions = mock(ActiveSessionRepository.class);
        var jwt = new JwtService("synthetic-test-key-for-the-jwt-filter-only");
        var identity = mock(ActiveSessionRepository.SessionIdentity.class);
        when(identity.getId()).thenReturn(USER_ID);
        when(identity.getEmail()).thenReturn(DEMO_USER.getEmail());
        when(identity.getRole()).thenReturn(UserRole.USER);
        when(identity.getLastActivityAt()).thenReturn(LocalDateTime.now());
        when(sessions.findActiveIdentity("test-session", DEMO_USER.getEmail())).thenReturn(Optional.of(identity));
        var request = new MockHttpServletRequest("GET", "/api/transactions/my/page");
        request.addHeader("Authorization", "Bearer " + jwt.generateToken(DEMO_USER, "test-session"));
        var chain = new MockFilterChain();
        new JwtAuthenticationFilter(jwt, sessions).doFilter(request, new MockHttpServletResponse(), chain);
        assertEquals(request, chain.getRequest());
        assertEquals(new AuthenticatedUser(USER_ID, DEMO_USER.getEmail(), "test-session"),
                SecurityContextHolder.getContext().getAuthentication().getPrincipal());
        verify(sessions).findActiveIdentity("test-session", DEMO_USER.getEmail());
        verifyNoMoreInteractions(sessions);
    }

    @Test
    void paymentFailureIsAuditedAfterTheAnalyzerAndBeforeReportingInvalidPin() {
        var fixture = new PaymentFixture();
        var analysis = new PythonFraudAnalysisResponse();
        analysis.setBehavioralRisk(0.0);
        when(fixture.analyzer.analyze(any())).thenReturn(analysis);
        var databaseTransaction = new SimpleTransactionStatus();
        when(fixture.manager.getTransaction(any())).thenReturn(databaseTransaction);
        when(fixture.users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(DEMO_USER));
        when(fixture.risk.evaluate(eq(USER_ID), same(fixture.request), eq(false), same(fixture.history), any()))
                .thenReturn(new FraudRiskService.RiskScores(0, 0, 0, 0));

        assertThrows(InvalidPinException.class, () -> fixture.service.makePayment(USER_ID, fixture.request));

        var saved = ArgumentCaptor.forClass(Transaction.class);
        var order = inOrder(fixture.transactions, fixture.analyzer, fixture.manager, fixture.assessments);
        order.verify(fixture.transactions).findTop20ByUserIdOrderByCreatedAtDescIdDesc(USER_ID);
        order.verify(fixture.analyzer).analyze(any());
        order.verify(fixture.manager).getTransaction(any());
        order.verify(fixture.transactions).findTop20ByUserIdOrderByCreatedAtDescIdDesc(USER_ID);
        order.verify(fixture.transactions).save(saved.capture());
        order.verify(fixture.assessments).save(any());
        order.verify(fixture.manager).commit(databaseTransaction);
        assertEquals(TransactionStatus.FAILED, saved.getValue().getStatus());
        verify(fixture.transactions, times(2)).findTop20ByUserIdOrderByCreatedAtDescIdDesc(USER_ID);
    }

    @Test
    void unavailableAnalyzerPreventsPaymentWrites() {
        var fixture = new PaymentFixture();
        when(fixture.analyzer.analyze(any())).thenThrow(new FraudAnalysisUnavailableException());

        assertThrows(FraudAnalysisUnavailableException.class, () -> fixture.service.makePayment(USER_ID, fixture.request));

        verifyNoInteractions(fixture.manager, fixture.assessments, fixture.risk);
        verify(fixture.transactions, never()).save(any());
    }

    @Test
    void missingAnalyzerUrlFailsAsServiceUnavailable() {
        var analysis = new PythonFraudAnalysisService(RestClient.builder(), "");
        assertThrows(FraudAnalysisUnavailableException.class, () -> analysis.analyze(null));
    }

    private static final class PaymentFixture {
        private final UserRepository users = mock(UserRepository.class);
        private final TransactionRepository transactions = mock(TransactionRepository.class);
        private final FraudAssessmentRepository assessments = mock(FraudAssessmentRepository.class);
        private final FraudRiskService risk = mock(FraudRiskService.class);
        private final PythonFraudAnalysisService analyzer = mock(PythonFraudAnalysisService.class);
        private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        private final List<Transaction> history = List.of();
        private final PaymentRequest request = new PaymentRequest();

        private final TransactionService service = new TransactionService(users, transactions, mock(PasswordEncoder.class),
                risk, assessments, mock(FraudRuleResultRepository.class), mock(ActiveSessionRepository.class),
                analyzer, manager, mock(AdminSummaryCache.class), java.time.Clock.systemDefaultZone());

        private PaymentFixture() {
            request.setAmount(BigDecimal.ONE);
            request.setIdempotencyKey(java.util.UUID.randomUUID());
            request.setLatitude(28.0);
            request.setLongitude(77.0);
            request.setPin("test-pin");
            when(users.findById(USER_ID)).thenReturn(Optional.of(DEMO_USER));
            when(transactions.findTop20ByUserIdOrderByCreatedAtDescIdDesc(USER_ID)).thenReturn(history);
        }
    }
}
