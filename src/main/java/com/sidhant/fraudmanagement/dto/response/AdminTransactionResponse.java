package com.sidhant.fraudmanagement.dto.response;

import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.entity.FraudAssessment;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class AdminTransactionResponse {

    private String transactionId;

    private Long userId;

    private String userName;

    private String userEmail;

    private BigDecimal amount;

    private Double latitude;

    private Double longitude;

    private Integer riskScore;

    private String triggeredRules;

    private TransactionStatus status;
    private boolean challengeExpired;

    public boolean isChallengeExpired() { return challengeExpired; }

    private LocalDateTime createdAt;

    private Double springRiskScore;

    private Double pythonBehavioralRisk;

    private Double combinedRisk;


    private Double averageAmount;

    private Double maximumAmount;

    private Double minimumAmount;

    private Integer transactionCount;

    private Integer successfulTransactions;

    private Integer failedTransactions;

    private Double failedTransactionRatio;

    private Double amountDeviationPercentage;

    private Double amountBehaviorRisk;

    private Double failureBehaviorRisk;

    private Double frequencyBehaviorRisk;

    private Double locationBehaviorRisk;

    private String behaviorCategory;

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
        if (assessment != null) {
            copyAssessment(assessment);
        }
    }

    private void copyAssessment(FraudAssessment assessment) {
        this.riskScore = assessment.getRiskScore();
        this.springRiskScore = assessment.getSpringRiskScore();
        this.pythonBehavioralRisk = assessment.getPythonBehavioralRisk();
        this.combinedRisk = assessment.getCombinedRisk();
        this.averageAmount = assessment.getAverageAmount();
        this.maximumAmount = assessment.getMaximumAmount();
        this.minimumAmount = assessment.getMinimumAmount();
        this.transactionCount = assessment.getTransactionCount();
        this.successfulTransactions = assessment.getSuccessfulTransactions();
        this.failedTransactions = assessment.getFailedTransactions();
        this.failedTransactionRatio = assessment.getFailedTransactionRatio();
        this.amountDeviationPercentage = assessment.getAmountDeviationPercentage();
        this.amountBehaviorRisk = assessment.getAmountBehaviorRisk();
        this.failureBehaviorRisk = assessment.getFailureBehaviorRisk();
        this.frequencyBehaviorRisk = assessment.getFrequencyBehaviorRisk();
        this.locationBehaviorRisk = assessment.getLocationBehaviorRisk();
        this.behaviorCategory = assessment.getBehaviorCategory();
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
