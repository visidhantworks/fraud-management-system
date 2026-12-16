package com.sidhant.fraudmanagement.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.sidhant.fraudmanagement.dto.request.PythonFraudAnalysisRequest;
import java.util.Set;

public class PythonFraudAnalysisResponse {

    @JsonProperty("average_amount")
    private Double averageAmount;

    @JsonProperty("maximum_amount")
    private Double maximumAmount;

    @JsonProperty("minimum_amount")
    private Double minimumAmount;

    @JsonProperty("transaction_count")
    private Integer transactionCount;

    @JsonProperty("successful_transactions")
    private Integer successfulTransactions;

    @JsonProperty("failed_transactions")
    private Integer failedTransactions;

    @JsonProperty("failed_transaction_ratio")
    private Double failedTransactionRatio;

    @JsonProperty("amount_deviation_percentage")
    private Double amountDeviationPercentage;
    @JsonProperty("amount_behavior_risk")
    private Double amountBehaviorRisk;

    @JsonProperty("failure_behavior_risk")
    private Double failureBehaviorRisk;

    @JsonProperty("frequency_behavior_risk")
    private Double frequencyBehaviorRisk;

    @JsonProperty("location_behavior_risk")
    private Double locationBehaviorRisk;

    @JsonProperty("behavioral_risk")
    private Double behavioralRisk;

    @JsonProperty("behavior_category")
    private String behaviorCategory;

    /** The analyzer is a security boundary: reject missing, non-finite or inconsistent results. */
    public boolean isValidFor(PythonFraudAnalysisRequest request) {
        if (request == null || request.getTransactionHistory() == null
                || !nonnegative(averageAmount) || !nonnegative(maximumAmount) || !nonnegative(minimumAmount)
                || minimumAmount > averageAmount || averageAmount > maximumAmount
                || transactionCount == null || successfulTransactions == null || failedTransactions == null
                || successfulTransactions < 0 || failedTransactions < 0
                || transactionCount != request.getTransactionHistory().size()
                || (long) successfulTransactions + failedTransactions > transactionCount
                || !percent(failedTransactionRatio) || !nonnegative(amountDeviationPercentage)
                || !percent(amountBehaviorRisk) || !percent(failureBehaviorRisk)
                || !percent(frequencyBehaviorRisk) || !percent(locationBehaviorRisk) || !percent(behavioralRisk)
                || behaviorCategory == null
                || !Set.of("NORMAL", "SLIGHTLY_ABNORMAL", "HIGHLY_ABNORMAL").contains(behaviorCategory)) {
            return false;
        }

        long expectedSuccess = request.getTransactionHistory().stream()
                .filter(t -> "SUCCESS".equalsIgnoreCase(t.getStatus())).count();
        long expectedFailure = request.getTransactionHistory().stream()
                .filter(t -> "FAILED".equalsIgnoreCase(t.getStatus())).count();
        double expectedRatio = transactionCount == 0 ? 0 : (100.0 * expectedFailure / transactionCount);
        if (successfulTransactions != expectedSuccess || failedTransactions != expectedFailure
                || Math.abs(failedTransactionRatio - expectedRatio) > 0.011) return false;

        // Python rounds the individual risks and the weighted aggregate to two decimals.
        double weighted = amountBehaviorRisk * 0.25 + failureBehaviorRisk * 0.20
                + frequencyBehaviorRisk * 0.30 + locationBehaviorRisk * 0.25;
        if (Math.abs(behavioralRisk - weighted) > 0.02) return false;
        if (transactionCount == 0 && (maximumAmount != 0 || averageAmount != 0 || minimumAmount != 0
                || amountDeviationPercentage != 0 || behavioralRisk != 0
                || amountBehaviorRisk != 0 || failureBehaviorRisk != 0
                || frequencyBehaviorRisk != 0 || locationBehaviorRisk != 0)) return false;

        // The category is calculated before rounding; allow rounding at its two boundaries.
        return switch (behaviorCategory) {
            case "NORMAL" -> behavioralRisk <= 30.01;
            case "SLIGHTLY_ABNORMAL" -> behavioralRisk >= 29.99 && behavioralRisk <= 60.01;
            case "HIGHLY_ABNORMAL" -> behavioralRisk >= 59.99;
            default -> false;
        };
    }

    private static boolean nonnegative(Double value) {
        return value != null && Double.isFinite(value) && value >= 0;
    }

    private static boolean percent(Double value) {
        return nonnegative(value) && value <= 100;
    }

    public PythonFraudAnalysisResponse() {
    }

    public Double getAverageAmount() {
        return averageAmount;
    }

    public void setAverageAmount(Double averageAmount) {
        this.averageAmount = averageAmount;
    }

    public Double getMaximumAmount() {
        return maximumAmount;
    }

    public void setMaximumAmount(Double maximumAmount) {
        this.maximumAmount = maximumAmount;
    }

    public Double getMinimumAmount() {
        return minimumAmount;
    }

    public void setMinimumAmount(Double minimumAmount) {
        this.minimumAmount = minimumAmount;
    }

    public Integer getTransactionCount() {
        return transactionCount;
    }

    public void setTransactionCount(Integer transactionCount) {
        this.transactionCount = transactionCount;
    }

    public Integer getSuccessfulTransactions() {
        return successfulTransactions;
    }

    public void setSuccessfulTransactions(Integer successfulTransactions) {
        this.successfulTransactions = successfulTransactions;
    }

    public Integer getFailedTransactions() {
        return failedTransactions;
    }

    public void setFailedTransactions(Integer failedTransactions) {
        this.failedTransactions = failedTransactions;
    }

    public Double getFailedTransactionRatio() {
        return failedTransactionRatio;
    }

    public void setFailedTransactionRatio(Double failedTransactionRatio) {
        this.failedTransactionRatio = failedTransactionRatio;
    }

    public Double getAmountDeviationPercentage() {
        return amountDeviationPercentage;
    }

    public void setAmountDeviationPercentage(Double amountDeviationPercentage) {
        this.amountDeviationPercentage = amountDeviationPercentage;
    }
    public Double getAmountBehaviorRisk() {
    return amountBehaviorRisk;
    }

    public void setAmountBehaviorRisk(Double amountBehaviorRisk) {
        this.amountBehaviorRisk = amountBehaviorRisk;
    }

    public Double getFailureBehaviorRisk() {
        return failureBehaviorRisk;
    }

    public void setFailureBehaviorRisk(Double failureBehaviorRisk) {
        this.failureBehaviorRisk = failureBehaviorRisk;
    }

    public Double getFrequencyBehaviorRisk() {
        return frequencyBehaviorRisk;
    }

    public void setFrequencyBehaviorRisk(Double frequencyBehaviorRisk) {
        this.frequencyBehaviorRisk = frequencyBehaviorRisk;
    }

    public Double getLocationBehaviorRisk() {
        return locationBehaviorRisk;
    }

    public void setLocationBehaviorRisk(Double locationBehaviorRisk) {
        this.locationBehaviorRisk = locationBehaviorRisk;
    }

    public Double getBehavioralRisk() {
        return behavioralRisk;
    }

    public void setBehavioralRisk(Double behavioralRisk) {
        this.behavioralRisk = behavioralRisk;
    }

    public String getBehaviorCategory() {
        return behaviorCategory;
    }

    public void setBehaviorCategory(String behaviorCategory) {
        this.behaviorCategory = behaviorCategory;
    }
}