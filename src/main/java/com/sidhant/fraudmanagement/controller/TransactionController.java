package com.sidhant.fraudmanagement.controller;

import com.sidhant.fraudmanagement.dto.request.PaymentRequest;
import com.sidhant.fraudmanagement.dto.request.SecurityChallengeRequest;
import com.sidhant.fraudmanagement.dto.response.TransactionPage;
import com.sidhant.fraudmanagement.dto.response.TransactionResponse;
import com.sidhant.fraudmanagement.security.AuthenticatedUser;
import com.sidhant.fraudmanagement.service.TransactionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/transactions")
@PreAuthorize("hasRole('USER')")
public class TransactionController {

    private final TransactionService transactionService;

    public TransactionController(TransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @PostMapping
    public TransactionResponse makePayment(@AuthenticationPrincipal AuthenticatedUser user,
                                           @Valid @RequestBody PaymentRequest request) {
        return transactionService.makePayment(user.id(), request);
    }

    @GetMapping("/my")
    public List<TransactionResponse> getMyTransactions(@AuthenticationPrincipal AuthenticatedUser user) {
        return transactionService.getMyTransactions(user.id());
    }

    @GetMapping("/my/page")
    public TransactionPage<TransactionResponse> getMyTransactionPage(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(required = false) @Size(max = 256) String cursor
    ) {
        if (page > 1000 && (cursor == null || cursor.isEmpty())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Use a cursor for deep pagination");
        }
        return transactionService.getMyTransactionPage(user.id(), page, cursor);
    }

    @GetMapping("/{transactionId}/status")
    public TransactionResponse getPaymentStatus(@AuthenticationPrincipal AuthenticatedUser user,
                                                @PathVariable @Size(max = 50) String transactionId) {
        return transactionService.getPaymentStatus(user.id(), transactionId);
    }

    @PostMapping("/security-challenge")
    public TransactionResponse verifySecurityChallenge(@AuthenticationPrincipal AuthenticatedUser user,
                                                       @Valid @RequestBody SecurityChallengeRequest request) {
        return transactionService.verifySecurityChallenge(user.id(), request);
    }
}
