package com.sidhant.fraudmanagement.dto.response;

import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.entity.Transaction;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Instant;

public class TransactionResponse {

    private final String transactionId;
    private final Long userId;
    private final BigDecimal amount;
    private final Double latitude;
    private final Double longitude;
    private final TransactionStatus status;
    private final LocalDateTime createdAt;
    private final String securityQuestion;
    private final String message;
    private final Instant challengeExpiresAt;
    private final Long challengeRemainingMillis;
    private final boolean challengeExpired;

    public Long getChallengeRemainingMillis() { return challengeRemainingMillis; }
    public Instant getChallengeExpiresAt() { return challengeExpiresAt; }
    public boolean isChallengeExpired() { return challengeExpired; }

    public TransactionResponse(Transaction transaction, Long userId, String securityQuestion, String message) {
        this(transaction, userId, securityQuestion, message, null, null);
    }

    public TransactionResponse(Transaction transaction, Long userId, String securityQuestion, String message,
                               Instant challengeExpiresAt, Long challengeRemainingMillis) {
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
        this.challengeExpiresAt = challengeExpiresAt;
        this.challengeRemainingMillis = challengeRemainingMillis;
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
