package com.sidhant.fraudmanagement.service;

import com.sidhant.fraudmanagement.dto.request.PaymentRequest;
import com.sidhant.fraudmanagement.dto.request.PythonFraudAnalysisRequest;
import com.sidhant.fraudmanagement.dto.request.PythonTransactionData;
import com.sidhant.fraudmanagement.dto.request.SecurityChallengeRequest;
import com.sidhant.fraudmanagement.dto.response.PythonFraudAnalysisResponse;
import com.sidhant.fraudmanagement.dto.response.TransactionPage;
import com.sidhant.fraudmanagement.dto.response.TransactionResponse;
import com.sidhant.fraudmanagement.entity.FraudAssessment;
import com.sidhant.fraudmanagement.entity.FraudRuleResult;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.enums.UserRole;
import com.sidhant.fraudmanagement.exception.AdminPaymentException;
import com.sidhant.fraudmanagement.exception.InvalidPinException;
import com.sidhant.fraudmanagement.exception.IdempotencyConflictException;
import com.sidhant.fraudmanagement.exception.PaymentBusyException;
import com.sidhant.fraudmanagement.exception.PaginationRequiredException;
import com.sidhant.fraudmanagement.exception.TransactionBlockedException;
import com.sidhant.fraudmanagement.exception.TransactionFailedException;
import com.sidhant.fraudmanagement.exception.UserNotFoundException;
import com.sidhant.fraudmanagement.repository.ActiveSessionRepository;
import com.sidhant.fraudmanagement.repository.FraudAssessmentRepository;
import com.sidhant.fraudmanagement.repository.FraudRuleResultRepository;
import com.sidhant.fraudmanagement.repository.TransactionRepository;
import com.sidhant.fraudmanagement.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.Instant;
import java.time.Duration;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class TransactionService {

    private static final Logger log = LoggerFactory.getLogger(TransactionService.class);
    public static final Duration CHALLENGE_LIFETIME = Duration.ofMinutes(2);
    private static final int EXPIRY_BATCH_SIZE = 100;
    private static final int HISTORY_PAGE_SIZE = 25;
    private static final int LEGACY_LIMIT = 500;
    private static final int MAX_HISTORY_RETRIES = 6;
    private static final String LOCKED_MESSAGE = "Transactions are temporarily restricted due to unusual activity.";
    private static final String TRANSACTION_NOT_FOUND = "Transaction not found";
    private static final String CHALLENGE_REQUIRED_MESSAGE = "Additional authentication required.";
    private static final String CANCELLED_MESSAGE = "Payment cancelled because the two-minute security challenge expired. Please start a new payment.";
    private final AdminSummaryCache summaryCache;
    private final Clock clock;

    private final UserRepository userRepository;
    private final TransactionRepository transactionRepository;
    private final PasswordEncoder passwordEncoder;
    private final FraudRiskService fraudRiskService;
    private final FraudAssessmentRepository fraudAssessmentRepository;
    private final FraudRuleResultRepository fraudRuleResultRepository;
    private final ActiveSessionRepository activeSessionRepository;
    private final PythonFraudAnalysisService pythonFraudAnalysisService;
    private final TransactionTemplate paymentWrites;

    public TransactionService(
            UserRepository userRepository,
            TransactionRepository transactionRepository,
            PasswordEncoder passwordEncoder,
            FraudRiskService fraudRiskService,
            FraudAssessmentRepository fraudAssessmentRepository,
            FraudRuleResultRepository fraudRuleResultRepository,
            ActiveSessionRepository activeSessionRepository,
            PythonFraudAnalysisService pythonFraudAnalysisService,
            PlatformTransactionManager transactionManager, AdminSummaryCache summaryCache, Clock clock
    ) {
        this.userRepository = userRepository;
        this.transactionRepository = transactionRepository;
        this.passwordEncoder = passwordEncoder;
        this.fraudRiskService = fraudRiskService;
        this.fraudAssessmentRepository = fraudAssessmentRepository;
        this.fraudRuleResultRepository = fraudRuleResultRepository;
        this.activeSessionRepository = activeSessionRepository;
        this.pythonFraudAnalysisService = pythonFraudAnalysisService;
        paymentWrites = new TransactionTemplate(transactionManager);
        this.summaryCache = summaryCache;
        this.clock = clock;
    }

    public TransactionResponse makePayment(Long userId, PaymentRequest request) {
        if (request == null || request.getIdempotencyKey() == null
                || !validCoordinate(request.getLatitude(), 90) || !validCoordinate(request.getLongitude(), 180)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A payment key and valid latitude/longitude are required.");
        }
        User snapshot = findUser(userId);
        requirePaymentUser(snapshot);
        // Fast replay path: never rerun the analyzer or count a duplicate as a new attempt.
        if (transactionRepository.existsByUserIdAndIdempotencyKey(userId, request.getIdempotencyKey())) {
            return finishPayment(paymentWrites.execute(context -> {
                User user = findLockedUser(userId);
                Transaction existing = transactionRepository.findByUserIdAndIdempotencyKey(userId, request.getIdempotencyKey())
                        .orElseThrow(PaymentBusyException::new);
                return replay(user, request, existing);
            }));
        }

        LocalDateTime now = LocalDateTime.now(clock);
        if (isLocked(snapshot, now)) {
            activeSessionRepository.closeSession(userId, now);
            throw new TransactionBlockedException(LOCKED_MESSAGE);
        }

        String pinHash = snapshot.getPinHash();
        boolean pinValid = passwordEncoder.matches(request.getPin(), pinHash);
        List<Transaction> recentTransactions = transactionRepository.findTop20ByUserIdOrderByCreatedAtDescIdDesc(userId);
        for (int attempt = 0; attempt < MAX_HISTORY_RETRIES; attempt++) {
            List<Transaction> analyzedHistory = recentTransactions;
            PythonTransactionData current = new PythonTransactionData(
                    request.getAmount(), "SUCCESS", request.getLatitude(), request.getLongitude(), LocalDateTime.now(clock));
            List<PythonTransactionData> history = analyzedHistory.stream()
                    .map(transaction -> new PythonTransactionData(transaction.getAmount(), transaction.getStatus().name(),
                            transaction.getLatitude(), transaction.getLongitude(), transaction.getCreatedAt()))
                    .toList();
            PythonFraudAnalysisResponse analysis = pythonFraudAnalysisService.analyze(
                    new PythonFraudAnalysisRequest(userId, current, history));
            try {
                return finishPayment(paymentWrites.execute(context ->
                        recordPayment(userId, request, pinHash, pinValid, analyzedHistory, analysis)));
            } catch (HistoryChanged changed) {
                // The database user lock has been released. Analyze the newer snapshot outside the write transaction.
                recentTransactions = changed.history;
            }
        }
        throw new PaymentBusyException();
    }

    private record PaymentOutcome(TransactionResponse response, boolean invalidPin) {}

    private TransactionResponse finishPayment(PaymentOutcome outcome) {
        if (outcome == null) {
            throw new TransactionBlockedException(LOCKED_MESSAGE);
        }
        if (outcome.response().getStatus() == TransactionStatus.BLOCKED) {
            throw new TransactionBlockedException("Transaction blocked due to security checks. Please sign in again.",
                    outcome.response().getTransactionId());
        }
        if (outcome.invalidPin()) throw new InvalidPinException("Invalid PIN");
        return outcome.response();
    }

    // Called with the user row locked, so a simultaneous request with the same key sees
    // the committed transaction, even when both requests originally analyzed the same history.
    private PaymentOutcome replay(User user, PaymentRequest request, Transaction existing) {
        if (existing.getAmount().compareTo(request.getAmount()) != 0
                || !sameCoordinate(existing.getLatitude(), request.getLatitude())
                || !sameCoordinate(existing.getLongitude(), request.getLongitude())) {
            throw new IdempotencyConflictException();
        }
        var assessment = findAssessment(existing);
        expireIfDue(existing, assessment, clock.instant());
        // The PIN is never stored as part of a replay fingerprint. A corrected PIN is
        // a new attempt and must use a new key; replay only reports the existing decision.
        TransactionStatus status = existing.getStatus();
        if (status == TransactionStatus.BLOCKED) activeSessionRepository.closeSession(user.getId(), LocalDateTime.now(clock));
        boolean invalidPin = status == TransactionStatus.FAILED && !assessment.isSecurityChallengeRequired();
        String question = status == TransactionStatus.SECURITY_CHALLENGE_REQUIRED ? user.getSecurityQuestion() : null;
        String message = existing.isChallengeExpired() ? CANCELLED_MESSAGE
                : switch (status) {
                    case SUCCESS -> "Payment already approved.";
                    case SECURITY_CHALLENGE_REQUIRED -> CHALLENGE_REQUIRED_MESSAGE;
                    case FAILED -> "Payment already rejected.";
                    case BLOCKED -> "Payment already blocked.";
                };
        return new PaymentOutcome(response(existing, user.getId(), question, message), invalidPin);
    }

    private static boolean validCoordinate(Double value, double limit) {
        return value != null && Double.isFinite(value) && Math.abs(value) <= limit;
    }

    private static boolean sameCoordinate(Double first, Double second) {
        // Replay fingerprints must match exactly; an epsilon could accept a changed
        // payment. Normalize signed zero because both represent the same coordinate.
        return first != null && second != null
                && Double.compare(first + 0.0, second + 0.0) == 0;
    }

    private record HistoryEntry(String id, TransactionStatus status, java.math.BigDecimal amount,
                                Double latitude, Double longitude, LocalDateTime createdAt) {
        static HistoryEntry of(Transaction tx) {
            return new HistoryEntry(tx.getTransactionId(), tx.getStatus(), tx.getAmount(),
                    tx.getLatitude(), tx.getLongitude(), tx.getCreatedAt());
        }
    }

    private static final class HistoryChanged extends RuntimeException {
        private final transient List<Transaction> history;
        private HistoryChanged(List<Transaction> history) {
            super(null, null, false, false);
            this.history = history;
        }
    }

    private PaymentOutcome recordPayment(Long userId, PaymentRequest request, String checkedPinHash,
                                              boolean pinValid, List<Transaction> recentTransactions,
                                              PythonFraudAnalysisResponse analysis) {
        User user = findLockedUser(userId);
        LocalDateTime now = LocalDateTime.now(clock);
        var existing = transactionRepository.findByUserIdAndIdempotencyKey(userId, request.getIdempotencyKey());
        if (existing.isPresent()) return replay(user, request, existing.get());

        if (isLocked(user, now)) {
            activeSessionRepository.closeSession(userId, now);
            return null;
        }

        List<Transaction> currentHistory = transactionRepository.findTop20ByUserIdOrderByCreatedAtDescIdDesc(userId);
        if (!recentTransactions.stream().map(HistoryEntry::of).toList()
                .equals(currentHistory.stream().map(HistoryEntry::of).toList())) {
            throw new HistoryChanged(currentHistory);
        }

        if (!Objects.equals(checkedPinHash, user.getPinHash())) {
            pinValid = passwordEncoder.matches(request.getPin(), user.getPinHash());
        }
        FraudRiskService.RiskScores risks = fraudRiskService.evaluate(userId, request, pinValid, recentTransactions, now);
        double combinedRisk = risks.total() + analysis.getBehavioralRisk();
        TransactionStatus status = TransactionStatus.forPayment(combinedRisk, pinValid);

        Transaction transaction = createTransaction(user, request, status, now);
        FraudAssessment assessment = createAssessment(transaction, risks, analysis, combinedRisk, now);

        saveTriggeredRule(assessment, FraudRiskService.AMOUNT_RULE, risks.amount(), now);
        saveTriggeredRule(assessment, FraudRiskService.FREQUENCY_RULE, risks.frequency(), now);
        saveTriggeredRule(assessment, FraudRiskService.LOCATION_RULE, risks.location(), now);
        saveTriggeredRule(assessment, FraudRiskService.FAILED_ATTEMPTS_RULE, risks.failedAttempts(), now);

        if (status == TransactionStatus.BLOCKED) {
            user.setTransactionLockedUntil(now.plusMinutes(20));
            activeSessionRepository.closeSession(userId, now);
        } else if (user.getTransactionLockedUntil() != null) {
            user.setTransactionLockedUntil(null);
        }

        summaryCache.invalidateAfterCommit();
        TransactionResponse result = switch (status) {
            case SECURITY_CHALLENGE_REQUIRED -> response(transaction, userId, user.getSecurityQuestion(),
                    CHALLENGE_REQUIRED_MESSAGE);
            case SUCCESS -> response(transaction, userId, null, "Payment successful.");
            case BLOCKED, FAILED -> response(transaction, userId, null, null);
        };
        return new PaymentOutcome(result, status == TransactionStatus.FAILED);
    }

    private Transaction createTransaction(User user, PaymentRequest request, TransactionStatus status, LocalDateTime now) {
        Transaction transaction = new Transaction();
        transaction.setTransactionId("TXN-" + UUID.randomUUID());
        transaction.setIdempotencyKey(request.getIdempotencyKey());
        transaction.setUser(user);
        transaction.setAmount(request.getAmount());
        transaction.setLatitude(request.getLatitude());
        transaction.setLongitude(request.getLongitude());
        transaction.setStatus(status);
        transaction.setCreatedAt(now);
        transactionRepository.save(transaction);
        return transaction;
    }

    private FraudAssessment createAssessment(Transaction transaction, FraudRiskService.RiskScores risks,
                                             PythonFraudAnalysisResponse analysis, double combinedRisk, LocalDateTime now) {
        FraudAssessment assessment = new FraudAssessment();
        assessment.setTransaction(transaction);
        assessment.setRiskScore(risks.total());
        assessment.setSpringRiskScore((double) risks.total());
        assessment.setPythonBehavioralRisk(analysis.getBehavioralRisk());
        assessment.setCombinedRisk(combinedRisk);
        assessment.setAverageAmount(analysis.getAverageAmount());
        assessment.setMaximumAmount(analysis.getMaximumAmount());
        assessment.setMinimumAmount(analysis.getMinimumAmount());
        assessment.setTransactionCount(analysis.getTransactionCount());
        assessment.setSuccessfulTransactions(analysis.getSuccessfulTransactions());
        assessment.setFailedTransactions(analysis.getFailedTransactions());
        assessment.setFailedTransactionRatio(analysis.getFailedTransactionRatio());
        assessment.setAmountDeviationPercentage(analysis.getAmountDeviationPercentage());
        assessment.setAmountBehaviorRisk(analysis.getAmountBehaviorRisk());
        assessment.setFailureBehaviorRisk(analysis.getFailureBehaviorRisk());
        assessment.setFrequencyBehaviorRisk(analysis.getFrequencyBehaviorRisk());
        assessment.setLocationBehaviorRisk(analysis.getLocationBehaviorRisk());
        assessment.setBehaviorCategory(analysis.getBehaviorCategory());
        assessment.setSecurityChallengeRequired(transaction.getStatus() == TransactionStatus.SECURITY_CHALLENGE_REQUIRED);
        assessment.setSecurityChallengePassed(false);
        assessment.setDecision(transaction.getStatus().name());
        assessment.setCreatedAt(now);
        fraudAssessmentRepository.save(assessment);
        return assessment;
    }

    private FraudAssessment findAssessment(Transaction transaction) {
        return fraudAssessmentRepository.findByTransaction_Id(transaction.getId())
                .orElseThrow(() -> new TransactionFailedException("Fraud assessment not found"));
    }

    private void saveTriggeredRule(FraudAssessment assessment, String ruleCode, int riskPoints, LocalDateTime now) {
        if (riskPoints <= 0) {
            return;
        }
        FraudRuleResult result = new FraudRuleResult();
        result.setFraudAssessment(assessment);
        result.setRuleCode(ruleCode);
        result.setRiskPoints(riskPoints);
        result.setTriggered(true);
        result.setCreatedAt(now);
        fraudRuleResultRepository.save(result);
    }

    @Transactional(noRollbackFor = TransactionBlockedException.class)
    public TransactionResponse verifySecurityChallenge(Long userId, SecurityChallengeRequest request) {
        User user = findLockedUser(userId);
        LocalDateTime now = LocalDateTime.now(clock);
        if (isLocked(user, now)) {
            activeSessionRepository.closeSession(userId, now);
            throw new TransactionBlockedException(LOCKED_MESSAGE);
        }
        Transaction transaction = transactionRepository.findByTransactionIdAndUserId(request.getTransactionId(), userId)
                .orElseThrow(() -> new TransactionFailedException(TRANSACTION_NOT_FOUND));
        if (transaction.isChallengeExpired()) {
            return response(transaction, userId, null, CANCELLED_MESSAGE);
        }
        if (transaction.getStatus() != TransactionStatus.SECURITY_CHALLENGE_REQUIRED) {
            throw new TransactionFailedException("Security challenge is not required for this transaction");
        }

        FraudAssessment assessment = findAssessment(transaction);
        if (expireIfDue(transaction, assessment, clock.instant())) {
            return response(transaction, userId, null, CANCELLED_MESSAGE);
        }
        boolean answerCorrect = user.getSecurityAnswerHash() != null
                && passwordEncoder.matches(request.getAnswer(), user.getSecurityAnswerHash());
        // The answer may have been submitted just before the deadline but BCrypt
        // verification can finish after it. Never approve at or past two minutes.
        if (expireIfDue(transaction, assessment, clock.instant())) {
            return response(transaction, userId, null, CANCELLED_MESSAGE);
        }
        TransactionStatus status = answerCorrect ? TransactionStatus.SUCCESS : TransactionStatus.FAILED;
        transaction.setStatus(status);
        assessment.setSecurityChallengePassed(answerCorrect);
        assessment.setDecision(status.name());
        summaryCache.invalidateAfterCommit();
        return response(transaction, userId, null, answerCorrect
                ? "Security verification successful. Payment approved."
                : "Security verification failed. Payment rejected.");
    }

    private boolean challengeDue(Transaction tx, Instant now) {
        if (tx.getStatus() != TransactionStatus.SECURITY_CHALLENGE_REQUIRED) {
            return false;
        }
        return !now.isBefore(challengeDeadline(tx));
    }

    private Instant challengeDeadline(Transaction transaction) {
        LocalDateTime createdAt = transaction.getCreatedAt();
        if (createdAt == null) {
            // An incomplete payment record must never be approved.
            throw new TransactionFailedException("Transaction creation timestamp is missing.");
        }
        // Resolve the stored local timestamp once, then add elapsed time on the
        // absolute timeline. In a DST overlap the earlier offset fails closed.
        return createdAt.atZone(clock.getZone()).toInstant().plus(CHALLENGE_LIFETIME);
    }

    private boolean expireIfDue(Transaction tx, FraudAssessment assessment, Instant now) {
        if (!challengeDue(tx, now)) return false;
        tx.setStatus(TransactionStatus.FAILED);
        tx.setChallengeExpired(true);
        assessment.setSecurityChallengePassed(false);
        assessment.setDecision(TransactionStatus.FAILED.name());
        summaryCache.invalidateAfterCommit();
        return true;
    }

    // Close abandoned challenges even if the user never returns. Take locks in
    // the same order as payment/challenge verification, and commit each expiry separately.
    @Scheduled(initialDelay = 2_000, fixedDelay = 2_000)
    public void expireAbandonedChallenges() {
        var candidates = transactionRepository.findExpiryCandidates(
                TransactionStatus.SECURITY_CHALLENGE_REQUIRED,
                LocalDateTime.ofInstant(clock.instant().minus(CHALLENGE_LIFETIME), clock.getZone()),
                PageRequest.of(0, EXPIRY_BATCH_SIZE));
        for (var candidate : candidates) {
            try {
                paymentWrites.executeWithoutResult(context -> {
                    expireCandidate(candidate.getUserId(), candidate.getTransactionId());
                });
            } catch (RuntimeException failure) {
                log.warn("Could not expire challenge {} ({})", candidate.getTransactionId(),
                        failure.getClass().getSimpleName());
            }
        }
    }

    private void expireCandidate(Long userId, String transactionId) {
        if (userRepository.findByIdForUpdate(userId).isEmpty()) {
            return;
        }
        transactionRepository.findByTransactionIdAndUserId(transactionId, userId)
                .filter(tx -> tx.getStatus() == TransactionStatus.SECURITY_CHALLENGE_REQUIRED)
                .ifPresent(tx -> expireIfDue(tx, findAssessment(tx), clock.instant()));
    }

    @Transactional
    public TransactionResponse getPaymentStatus(Long userId, String transactionId) {
        User user = findLockedUser(userId);
        Transaction tx = transactionRepository.findByTransactionIdAndUserId(transactionId, userId)
                .orElseThrow(() -> new TransactionFailedException(TRANSACTION_NOT_FOUND));
        Instant now = clock.instant();
        if (challengeDue(tx, now)) {
            var assessment = findAssessment(tx);
            expireIfDue(tx, assessment, now);
        }
        String question = tx.getStatus() == TransactionStatus.SECURITY_CHALLENGE_REQUIRED
                ? user.getSecurityQuestion() : null;
        return response(tx, userId, question, tx.isChallengeExpired() ? CANCELLED_MESSAGE : null);
    }

    public List<TransactionResponse> getMyTransactions(Long userId) {
        Slice<Transaction> transactions = transactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(
                userId, PageRequest.of(0, LEGACY_LIMIT));
        if (transactions.hasNext()) throw new PaginationRequiredException();
        return historyResponses(transactions.getContent(), userId);
    }

    public TransactionPage<TransactionResponse> getMyTransactionPage(Long userId, int page) {
        return getMyTransactionPage(userId, page, null);
    }

    public TransactionPage<TransactionResponse> getMyTransactionPage(Long userId, int page, String cursor) {
        String scope = "user|" + userId;
        List<Transaction> visible;
        boolean hasNext;
        if (cursor == null || cursor.isEmpty()) {
            Slice<Transaction> transactions = transactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(
                    userId, PageRequest.of(cursor == null ? page : 0, HISTORY_PAGE_SIZE));
            visible = transactions.getContent();
            hasNext = transactions.hasNext();
        } else {
            var boundary = PageCursor.decode(cursor, scope);
            var rows = transactionRepository.findHistoryAfter(userId, boundary.createdAt(), boundary.id());
            hasNext = rows.size() > HISTORY_PAGE_SIZE;
            visible = rows.subList(0, Math.min(rows.size(), HISTORY_PAGE_SIZE));
        }
        String next = hasNext ? new PageCursor(visible.getLast().getCreatedAt(), visible.getLast().getId(), null)
                .encode(scope) : null;
        return new TransactionPage<>(historyResponses(visible, userId), page, hasNext, next);
    }

    private User findUser(Long userId) {
        return userRepository.findById(userId).orElseThrow(() -> new UserNotFoundException("User not found"));
    }

    private User findLockedUser(Long userId) {
        var user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new UserNotFoundException("User not found"));
        requirePaymentUser(user);
        return user;
    }

    private void requirePaymentUser(User user) {
        if (user.getRole() != UserRole.USER) {
            throw new AdminPaymentException("Admin cannot make payments");
        }
    }

    private boolean isLocked(User user, LocalDateTime now) {
        return user.getTransactionLockedUntil() != null && now.isBefore(user.getTransactionLockedUntil());
    }

    private List<TransactionResponse> historyResponses(List<Transaction> transactions, Long userId) {
        // A pending payment can be resumed after dismissing the dialog or signing in again.
        boolean pending = transactions.stream()
                .anyMatch(tx -> tx.getStatus() == TransactionStatus.SECURITY_CHALLENGE_REQUIRED);
        String question = pending ? findUser(userId).getSecurityQuestion() : null;
        return transactions.stream()
                .map(tx -> response(tx, userId,
                        tx.getStatus() == TransactionStatus.SECURITY_CHALLENGE_REQUIRED ? question : null, null))
                .toList();
    }

    private TransactionResponse response(Transaction transaction, Long userId, String question, String message) {
        if (transaction.getStatus() != TransactionStatus.SECURITY_CHALLENGE_REQUIRED) {
            return new TransactionResponse(transaction, userId, question, message);
        }
        Instant deadline = challengeDeadline(transaction);
        long remainingMillis = Math.max(0L, Duration.between(clock.instant(), deadline).toMillis());
        return new TransactionResponse(transaction, userId, question, message, deadline, remainingMillis);
    }
}
