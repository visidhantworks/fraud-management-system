package com.sidhant.fraudmanagement.exception;

public class TransactionBlockedException extends RuntimeException {
    private final String transactionId;

    public TransactionBlockedException(String message) {
        this(message, null);
    }

    public TransactionBlockedException(String message, String transactionId) {
        super(message);
        this.transactionId = transactionId;
    }

    public String getTransactionId() { return transactionId; }
}
