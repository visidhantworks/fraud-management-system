package com.sidhant.fraudmanagement.enums;

public enum TransactionStatus {

    SUCCESS,
    FAILED,
    BLOCKED,
    SECURITY_CHALLENGE_REQUIRED;

    public static final int CHALLENGE_THRESHOLD = 175;
    public static final int BLOCK_THRESHOLD = 200;

    public static TransactionStatus forPayment(double combinedRisk, boolean pinValid) {
        if (combinedRisk >= BLOCK_THRESHOLD) return BLOCKED;
        if (!pinValid) return FAILED;
        return combinedRisk >= CHALLENGE_THRESHOLD ? SECURITY_CHALLENGE_REQUIRED : SUCCESS;
    }
}
