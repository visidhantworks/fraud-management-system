package com.sidhant.fraudmanagement.dto.response;

import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.entity.Transaction;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Instant;

public class TransactionResponse {

    private String transactionId;
    private Long userId;
    private BigDecimal amount;
    private Double latitude;
    private Double longitude;
    private TransactionStatus status;
    private LocalDateTime createdAt;
    private String securityQuestion;
    private String message;
    private Instant challengeExpiresAt;
    private Long challengeRemainingMillis;
    private boolean challengeExpired;

    public Long getChallengeRemainingMillis() { return challengeRemainingMillis; }
    public void setChallengeRemainingMillis(Long challengeRemainingMillis) { this.challengeRemainingMillis = challengeRemainingMillis; }
    public Instant getChallengeExpiresAt() { return challengeExpiresAt; }
    public void setChallengeExpiresAt(Instant challengeExpiresAt) { this.challengeExpiresAt = challengeExpiresAt; }
    public boolean isChallengeExpired() { return challengeExpired; }

    public TransactionResponse(Transaction transaction, Long userId, String securityQuestion, String message) {
        this.transactionId = transaction.getTransactionId();
        this.userId = userId;
        this.amount = transaction.getAmount();
        this.latitude = transaction.getLatitude();
        this.longitude = transaction.getLongitude();
        this.status = transaction.getStatus();
        this.createdAt = transaction.getCreatedAt();
        this.securityQuestion = securityQuestion;
        this.message = message;
        this.challengeExpired = transaction.isChallengeExpired();
    }

    public String getTransactionId() {
        return transactionId;
    }

    public Long getUserId() {
        return userId;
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

    public TransactionStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
    public String getSecurityQuestion(){
        return securityQuestion;
    }
    public String getMessage(){
        return this.message;
    }
}
