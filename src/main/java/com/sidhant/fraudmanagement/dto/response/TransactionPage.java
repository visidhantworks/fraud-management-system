package com.sidhant.fraudmanagement.dto.response;

import java.util.List;

public record TransactionPage<T>(List<T> transactions, int page, boolean hasNext, String nextCursor) {
}
