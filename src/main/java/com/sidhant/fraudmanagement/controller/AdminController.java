package com.sidhant.fraudmanagement.controller;

import com.sidhant.fraudmanagement.dto.response.AdminTransactionPage;
import com.sidhant.fraudmanagement.dto.response.AdminTransactionResponse;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.service.AdminMonitoringService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminMonitoringService adminMonitoringService;

    public AdminController(
            AdminMonitoringService adminMonitoringService
    ) {
        this.adminMonitoringService = adminMonitoringService;
    }

    @GetMapping("/transactions")
    public ResponseEntity<List<AdminTransactionResponse>> getAllTransactions() {

        return ResponseEntity.ok(
                adminMonitoringService.getAllTransactions()
        );
    }

    @GetMapping("/transactions/page")
    public AdminTransactionPage getTransactionPage(
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(required = false) TransactionStatus status,
            @RequestParam(defaultValue = "") @Size(max = 200) String query,
            @RequestParam(defaultValue = "NONE") @Pattern(regexp = "NONE|ASC|DESC") String riskSort,
            @RequestParam(defaultValue = "DESC") @Pattern(regexp = "ASC|DESC") String dateSort,
            @RequestParam(defaultValue = "false") boolean includeSummary,
            @RequestParam(required = false) @Size(max = 256) String cursor
    ) {
        if (page > 1000 && (cursor == null || cursor.isEmpty())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Use a cursor for deep pagination");
        }
        return adminMonitoringService.getTransactionPage(page, status, query, riskSort, dateSort, includeSummary, cursor);
    }
}
