package com.sidhant.fraudmanagement.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<Map<String, String>> handleIdempotencyConflict(IdempotencyConflictException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "code", "IDEMPOTENCY_CONFLICT", "error", exception.getMessage()));
    }

    @ExceptionHandler(PaymentBusyException.class)
    public ResponseEntity<Map<String, String>> handlePaymentBusy() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "code", "PAYMENT_BUSY", "error", "Payment history changed during verification. Please retry."));
    }

    @ExceptionHandler(PaginationRequiredException.class)
    public ResponseEntity<Map<String, String>> handlePaginationRequired() {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of(
                "code", "PAGINATION_REQUIRED", "error", "This history exceeds the full-list limit of 500 records. Use the paginated endpoint."));
    }

    @ExceptionHandler(FraudAnalysisUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleFraudAnalysisUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                "code", "FRAUD_ANALYSIS_UNAVAILABLE",
                "error", "Fraud analysis is temporarily unavailable. Please try again shortly."
        ));
    }

    @ExceptionHandler(InvalidPinException.class)
    public ResponseEntity<Map<String, String>> handleInvalidPin(
            InvalidPinException exception) {

        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .body(Map.of(
                        "code", "INVALID_PIN",
                        "error", exception.getMessage()
                ));
    }

    @ExceptionHandler(TransactionFailedException.class)
    public ResponseEntity<Map<String, String>> handleTransactionFailed(
            TransactionFailedException exception) {

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Map.of(
                        "code", "PAYMENT_FAILED",
                        "error", exception.getMessage()
                ));
    }

    @ExceptionHandler(TransactionBlockedException.class)
    public ResponseEntity<Map<String, String>> handleTransactionBlocked(
            TransactionBlockedException exception) {

        Map<String, String> body = new java.util.HashMap<>();
        body.put("code", "PAYMENT_BLOCKED");
        body.put("error", exception.getMessage());
        if (exception.getTransactionId() != null) body.put("transactionId", exception.getTransactionId());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
    }

    @ExceptionHandler(UserNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleUserNotFound(
            UserNotFoundException exception) {

        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(Map.of(
                        "code", "USER_NOT_FOUND",
                        "error", exception.getMessage()
                ));
    }

    @ExceptionHandler(AdminPaymentException.class)
    public ResponseEntity<Map<String, String>> handleAdminPayment(
            AdminPaymentException exception) {

        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(Map.of(
                        "code", "ADMIN_PAYMENT_NOT_ALLOWED",
                        "error", exception.getMessage()
                ));
    }

    @ExceptionHandler(ActiveSessionException.class)
    public ResponseEntity<Map<String, String>> handleActiveSession(
            ActiveSessionException exception) {

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .body(Map.of(
                        "code", "ACTIVE_SESSION",
                        "error", exception.getMessage()
                ));
    }
}
