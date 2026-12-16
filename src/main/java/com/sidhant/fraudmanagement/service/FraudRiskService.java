package com.sidhant.fraudmanagement.service;

import com.sidhant.fraudmanagement.dto.request.PaymentRequest;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.repository.FraudRuleRepository;
import com.sidhant.fraudmanagement.repository.TransactionRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class FraudRiskService {

    static final String AMOUNT_RULE = "HIGH_TRANSACTION_AMOUNT";
    static final String FREQUENCY_RULE = "HIGH_TRANSACTION_FREQUENCY";
    static final String LOCATION_RULE = "UNUSUAL_LOCATION";
    static final String LOCATION_BUCKET_RULE = "LOCATION_BUCKET_RADIUS";
    static final String FAILED_ATTEMPTS_RULE = "HIGH_FAILED_ATTEMPTS";
    private static final List<String> RULE_CODES = List.of(
            AMOUNT_RULE, FREQUENCY_RULE, LOCATION_RULE, LOCATION_BUCKET_RULE, FAILED_ATTEMPTS_RULE);

    private record RuleConfig(BigDecimal threshold, Integer timeWindowMinutes, Integer riskPoints) {
        static RuleConfig of(FraudRuleRepository.Settings rule) {
            return new RuleConfig(rule.getThreshold(), rule.getTimeWindowMinutes(), rule.getRiskPoints());
        }
    }
    private record CachedRules(long revision, Map<String, RuleConfig> values) {}
    private volatile CachedRules cachedRules;

    private final FraudRuleRepository fraudRuleRepository;
    private final TransactionRepository transactionRepository;

    public FraudRiskService(FraudRuleRepository fraudRuleRepository, TransactionRepository transactionRepository) {
        this.fraudRuleRepository = fraudRuleRepository;
        this.transactionRepository = transactionRepository;
    }

    public RiskScores evaluate(Long userId, PaymentRequest request, boolean pinValid,
                               List<Transaction> recentTransactions, LocalDateTime now) {
        Map<String, RuleConfig> rules = rules();

        return new RiskScores(
                amountRisk(request.getAmount(), rules.get(AMOUNT_RULE)),
                frequencyRisk(userId, rules.get(FREQUENCY_RULE), now),
                locationRisk(request.getLatitude(), request.getLongitude(), recentTransactions,
                        rules.get(LOCATION_RULE), rules.get(LOCATION_BUCKET_RULE)),
                failedAttemptRisk(userId, !pinValid, rules.get(FAILED_ATTEMPTS_RULE), now)
        );
    }

    private Map<String, RuleConfig> rules() {
        long revision = fraudRuleRepository.currentRevision();
        CachedRules snapshot = cachedRules;
        if (snapshot != null && snapshot.revision() == revision) return snapshot.values();
        return refreshRules();
    }

    private synchronized Map<String, RuleConfig> refreshRules() {
        for (int attempt = 0; attempt < 3; attempt++) {
            long revision = fraudRuleRepository.currentRevision();
            if (cachedRules != null && cachedRules.revision() == revision) return cachedRules.values();
            var loaded = loadRules();
            if (revision == fraudRuleRepository.currentRevision()) {
                cachedRules = new CachedRules(revision, loaded);
                return loaded;
            }
        }
        // Rapidly changing rules: use a fresh database read without caching it.
        return loadRules();
    }

    private Map<String, RuleConfig> loadRules() {
        return Map.copyOf(fraudRuleRepository.findEnabledSettings(RULE_CODES).stream()
                .collect(Collectors.toMap(FraudRuleRepository.Settings::getRuleCode, RuleConfig::of)));
    }

    private int amountRisk(BigDecimal amount, RuleConfig rule) {
        return rule != null && rule.threshold() != null && amount.compareTo(rule.threshold()) > 0
                ? rule.riskPoints()
                : 0;
    }

    private int frequencyRisk(Long userId, RuleConfig rule, LocalDateTime now) {
        if (rule == null || rule.threshold() == null || rule.timeWindowMinutes() == null) {
            return 0;
        }
        long count = transactionRepository.countByUserIdAndCreatedAtAfter(
                userId, now.minusMinutes(rule.timeWindowMinutes()));
        long threshold = rule.threshold().longValue();
        return count >= threshold ? (int) ((count - threshold + 1) * rule.riskPoints()) : 0;
    }

    private int failedAttemptRisk(Long userId, boolean currentAttemptFailed, RuleConfig rule, LocalDateTime now) {
        if (rule == null || rule.threshold() == null || rule.timeWindowMinutes() == null) {
            return 0;
        }
        long count = transactionRepository.countByUserIdAndStatusAndCreatedAtAfter(
                userId, TransactionStatus.FAILED, now.minusMinutes(rule.timeWindowMinutes()));
        if (currentAttemptFailed) {
            count++;
        }
        return count >= rule.threshold().longValue() ? rule.riskPoints() : 0;
    }

    private int locationRisk(Double latitude, Double longitude, List<Transaction> recentTransactions,
                             RuleConfig rule, RuleConfig bucketRule) {
        if (latitude == null || longitude == null || rule == null || rule.threshold() == null
                || bucketRule == null || bucketRule.threshold() == null) {
            return 0;
        }

        double bucketRadius = bucketRule.threshold().doubleValue();
        Map<Location, Integer> locationBuckets = new HashMap<>();

        for (Transaction transaction : recentTransactions) {
            if (transaction.getLatitude() == null || transaction.getLongitude() == null) {
                continue;
            }
            Location current = new Location(transaction.getLatitude(), transaction.getLongitude());
            Location matchingBucket = locationBuckets.keySet().stream()
                    .filter(bucket -> distance(current, bucket) <= bucketRadius)
                    .findFirst()
                    .orElse(current);
            locationBuckets.merge(matchingBucket, 1, Integer::sum);
        }

        return locationBuckets.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .filter(bucket -> distance(new Location(latitude, longitude), bucket) > rule.threshold().doubleValue())
                .map(bucket -> rule.riskPoints())
                .orElse(0);
    }

    private double distance(Location first, Location second) {
        final double earthRadiusKm = 6371.0;
        double latitudeDifference = Math.toRadians(second.latitude() - first.latitude());
        double longitudeDifference = Math.toRadians(second.longitude() - first.longitude());
        double sinLatitude = Math.sin(latitudeDifference / 2);
        double sinLongitude = Math.sin(longitudeDifference / 2);
        double haversine = sinLatitude * sinLatitude
                + Math.cos(Math.toRadians(first.latitude())) * Math.cos(Math.toRadians(second.latitude()))
                * sinLongitude * sinLongitude;
        haversine = Math.max(0, Math.min(1, haversine));
        return earthRadiusKm * 2 * Math.atan2(Math.sqrt(haversine), Math.sqrt(1 - haversine));
    }

    public record RiskScores(int amount, int frequency, int location, int failedAttempts) {
        public int total() {
            return amount + frequency + location + failedAttempts;
        }
    }
}
