package com.sidhant.fraudmanagement.dto.response;

import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.entity.FraudAssessment;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class AdminTransactionResponse {

    private final String transactionId;

    private final Long userId;

    private final String userName;

    private final String userEmail;

    private final BigDecimal amount;

    private final Double latitude;

    private final Double longitude;

    private final Integer riskScore;

    private final String triggeredRules;

    private final TransactionStatus status;
    private final boolean challengeExpired;

    public boolean isChallengeExpired() { return challengeExpired; }

    private final LocalDateTime createdAt;

    private final Double springRiskScore;

    private final Double pythonBehavioralRisk;

    private final Double combinedRisk;


    private final Double averageAmount;

    private final Double maximumAmount;

    private final Double minimumAmount;

    private final Integer transactionCount;

    private final Integer successfulTransactions;

    private final Integer failedTransactions;

    private final Double failedTransactionRatio;

    private final Double amountDeviationPercentage;

    private final Double amountBehaviorRisk;

    private final Double failureBehaviorRisk;

    private final Double frequencyBehaviorRisk;

    private final Double locationBehaviorRisk;

    private final String behaviorCategory;

    public AdminTransactionResponse(Transaction transaction, FraudAssessment assessment, String triggeredRules) {
        this.transactionId = transaction.getTransactionId();
        this.userId = transaction.getUser().getId();
        this.userName = transaction.getUser().getName();
        this.userEmail = transaction.getUser().getEmail();
        this.amount = transaction.getAmount();
        this.latitude = transaction.getLatitude();
        this.longitude = transaction.getLongitude();
        this.triggeredRules = triggeredRules;
        this.status = transaction.getStatus();
        this.createdAt = transaction.getCreatedAt();
        this.challengeExpired = transaction.isChallengeExpired();

        this.riskScore = assessment == null ? null : assessment.getRiskScore();
        this.springRiskScore = assessment == null ? null : assessment.getSpringRiskScore();
        this.pythonBehavioralRisk = assessment == null ? null : assessment.getPythonBehavioralRisk();
        this.combinedRisk = assessment == null ? null : assessment.getCombinedRisk();
        this.averageAmount = assessment == null ? null : assessment.getAverageAmount();
        this.maximumAmount = assessment == null ? null : assessment.getMaximumAmount();
        this.minimumAmount = assessment == null ? null : assessment.getMinimumAmount();
        this.transactionCount = assessment == null ? null : assessment.getTransactionCount();
        this.successfulTransactions = assessment == null ? null : assessment.getSuccessfulTransactions();
        this.failedTransactions = assessment == null ? null : assessment.getFailedTransactions();
        this.failedTransactionRatio = assessment == null ? null : assessment.getFailedTransactionRatio();
        this.amountDeviationPercentage = assessment == null ? null : assessment.getAmountDeviationPercentage();
        this.amountBehaviorRisk = assessment == null ? null : assessment.getAmountBehaviorRisk();
        this.failureBehaviorRisk = assessment == null ? null : assessment.getFailureBehaviorRisk();
        this.frequencyBehaviorRisk = assessment == null ? null : assessment.getFrequencyBehaviorRisk();
        this.locationBehaviorRisk = assessment == null ? null : assessment.getLocationBehaviorRisk();
        this.behaviorCategory = assessment == null ? null : assessment.getBehaviorCategory();
    }

    public String getTransactionId() {
        return transactionId;
    }

    public Long getUserId() {
        return userId;
    }

    public String getUserName() {
        return userName;
    }

    public String getUserEmail() {
        return userEmail;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public Double getLatitude() {
        return latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public Integer getRiskScore() {
        return riskScore;
    }

    public String getTriggeredRules() {
        return triggeredRules;
    }

    public TransactionStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public Double getSpringRiskScore() {
        return springRiskScore;
    }

    public Double getPythonBehavioralRisk() {
        return pythonBehavioralRisk;
    }

    public Double getCombinedRisk() {
        return combinedRisk;
    }

    public Double getAverageAmount() {
        return averageAmount;
    }

    public Double getMaximumAmount() {
        return maximumAmount;
    }

    public Double getMinimumAmount() {
        return minimumAmount;
    }

    public Integer getTransactionCount() {
        return transactionCount;
    }

    public Integer getSuccessfulTransactions() {
        return successfulTransactions;
    }

    public Integer getFailedTransactions() {
        return failedTransactions;
    }

    public Double getFailedTransactionRatio() {
        return failedTransactionRatio;
    }

    public Double getAmountDeviationPercentage() {
        return amountDeviationPercentage;
    }

    public Double getAmountBehaviorRisk() {
        return amountBehaviorRisk;
    }

    public Double getFailureBehaviorRisk() {
        return failureBehaviorRisk;
    }

    public Double getFrequencyBehaviorRisk() {
        return frequencyBehaviorRisk;
    }

    public Double getLocationBehaviorRisk() {
        return locationBehaviorRisk;
    }

    public String getBehaviorCategory() {
        return behaviorCategory;
    }
}
