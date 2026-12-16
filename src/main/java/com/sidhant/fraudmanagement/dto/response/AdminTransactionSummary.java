package com.sidhant.fraudmanagement.dto.response;

import com.sidhant.fraudmanagement.enums.TransactionStatus;

public record AdminTransactionSummary(long total, long successful, long failed, long blocked, long highRisk) {
    public int getChallengeThreshold() {
        return TransactionStatus.CHALLENGE_THRESHOLD;
    }

    public int getBlockThreshold() {
        return TransactionStatus.BLOCK_THRESHOLD;
    }
}
