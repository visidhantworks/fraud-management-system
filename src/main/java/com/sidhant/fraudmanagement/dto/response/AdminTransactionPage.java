package com.sidhant.fraudmanagement.dto.response;

import java.util.List;

public record AdminTransactionPage(
        List<AdminTransactionResponse> transactions,
        int page,
        boolean hasNext,
        AdminTransactionSummary summary,
        String nextCursor
) {
}
