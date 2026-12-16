package com.sidhant.fraudmanagement.service;

import com.sidhant.fraudmanagement.dto.response.AdminTransactionSummary;
import com.sidhant.fraudmanagement.repository.AdminSearchRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Duration;

@Component
public class AdminSummaryCache {
    private static final long TTL = Duration.ofSeconds(2).toNanos();
    private final AdminSearchRepository search;
    private AdminTransactionSummary cached;
    private long expires;
    public AdminSummaryCache(AdminSearchRepository search) { this.search = search; }

    public synchronized AdminTransactionSummary get() {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) return search.summarize();
        long now = System.nanoTime();
        if (cached == null || now - expires >= 0) {
            cached = search.summarize();
            expires = System.nanoTime() + TTL;
        }
        return cached;
    }
    public void invalidateAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { invalidate(); }
            });
        } else invalidate();
    }
    private synchronized void invalidate() { cached = null; }
}
