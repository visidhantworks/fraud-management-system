package com.sidhant.fraudmanagement.exception;

public class IdempotencyConflictException extends RuntimeException {
    public IdempotencyConflictException() {
        super("This payment key was already used for a different payment. Review your transaction history.");
    }
}
