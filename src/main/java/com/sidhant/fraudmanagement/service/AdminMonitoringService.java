package com.sidhant.fraudmanagement.service;

import com.sidhant.fraudmanagement.dto.response.AdminTransactionPage;
import com.sidhant.fraudmanagement.dto.response.AdminTransactionResponse;
import com.sidhant.fraudmanagement.entity.FraudAssessment;
import com.sidhant.fraudmanagement.entity.FraudRuleResult;
import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.repository.FraudAssessmentRepository;
import com.sidhant.fraudmanagement.repository.FraudRuleResultRepository;
import com.sidhant.fraudmanagement.repository.TransactionRepository;
import com.sidhant.fraudmanagement.repository.AdminSearchRepository;
import com.sidhant.fraudmanagement.exception.PaginationRequiredException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class AdminMonitoringService {

    private static final int PAGE_SIZE = 25;
    private static final int LEGACY_LIMIT = 500;
    private final AdminSearchRepository searchRepository;
    private final AdminSummaryCache summaryCache;

    private final TransactionRepository transactionRepository;

    private final FraudAssessmentRepository fraudAssessmentRepository;

    private final FraudRuleResultRepository fraudRuleResultRepository;

    public AdminMonitoringService(

            TransactionRepository transactionRepository,

            FraudAssessmentRepository fraudAssessmentRepository,

            FraudRuleResultRepository fraudRuleResultRepository,
            AdminSearchRepository searchRepository, AdminSummaryCache summaryCache
    ) {

        this.transactionRepository = transactionRepository;
        this.fraudAssessmentRepository = fraudAssessmentRepository;
        this.fraudRuleResultRepository = fraudRuleResultRepository;
        this.searchRepository = searchRepository;
        this.summaryCache = summaryCache;

    }

    public List<AdminTransactionResponse> getAllTransactions() {
        var rows = searchRepository.findPage(null, "", "NONE", "DESC", null, 0, LEGACY_LIMIT + 1);
        if (rows.size() > LEGACY_LIMIT) throw new PaginationRequiredException();
        return loadDetails(orderedTransactions(rows));
    }

    public AdminTransactionPage getTransactionPage(int page, TransactionStatus status, String query,
                                                   String riskSort, String dateSort, boolean includeSummary) {
        return getTransactionPage(page, status, query, riskSort, dateSort, includeSummary, null);
    }

    public AdminTransactionPage getTransactionPage(int page, TransactionStatus status, String query,
                                                   String riskSort, String dateSort, boolean includeSummary, String cursor) {
        String search = query.strip().toLowerCase(Locale.ROOT);
        String scope = "admin|" + status + "|" + riskSort + "|" + dateSort + "|" + search;
        PageCursor boundary = cursor == null || cursor.isEmpty() ? null : PageCursor.decode(cursor, scope);
        int offset = cursor == null ? Math.multiplyExact(page, PAGE_SIZE) : 0;
        if (boundary == null && search.isEmpty() && "NONE".equals(riskSort)) {
            return datePage(page, status, dateSort, includeSummary, scope, offset);
        }
        var rows = searchRepository.findPage(status, search, riskSort, dateSort, boundary, offset, PAGE_SIZE + 1);
        boolean hasNext = rows.size() > PAGE_SIZE;
        var visible = rows.subList(0, Math.min(rows.size(), PAGE_SIZE));
        String next = hasNext ? visible.getLast().cursor().encode(scope) : null;
        return new AdminTransactionPage(loadDetails(orderedTransactions(visible)), page, hasNext,
                includeSummary ? summaryCache.get() : null, next);
    }

    private AdminTransactionPage datePage(int page, TransactionStatus status, String dateSort,
                                          boolean includeSummary, String scope, int offset) {
        // The date-only path loads entities directly from the ordered index.
        var direction = "ASC".equals(dateSort) ? Sort.Direction.ASC : Sort.Direction.DESC;
        var request = PageRequest.of(offset / PAGE_SIZE, PAGE_SIZE,
                Sort.by(direction, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        var slice = status == null ? transactionRepository.findAllBy(request)
                : transactionRepository.findByStatus(status, request);
        var transactions = slice.getContent();
        String next = null;
        if (slice.hasNext()) {
            var last = transactions.getLast();
            next = new PageCursor(last.getCreatedAt(), last.getId(), null).encode(scope);
        }
        return new AdminTransactionPage(loadDetails(transactions), page, slice.hasNext(),
                includeSummary ? summaryCache.get() : null, next);
    }

    private List<Transaction> orderedTransactions(List<AdminSearchRepository.Row> rows) {
        if (rows.isEmpty()) return List.of();
        var byId = transactionRepository.findByIdIn(rows.stream().map(AdminSearchRepository.Row::id).toList())
                .stream().collect(Collectors.toMap(Transaction::getId, Function.identity()));
        return rows.stream().map(row -> byId.get(row.id())).filter(java.util.Objects::nonNull).toList();
    }

    private List<AdminTransactionResponse> loadDetails(List<Transaction> transactions) {
        if (transactions.isEmpty()) {
            return List.of();
        }

        List<Long> transactionIds = transactions.stream().map(Transaction::getId).toList();
        List<FraudAssessment> assessments = fraudAssessmentRepository.findByTransaction_IdIn(transactionIds);
        Map<Long, FraudAssessment> byTransaction = assessments.stream().collect(
                Collectors.toMap(assessment -> assessment.getTransaction().getId(), Function.identity()));
        List<Long> assessmentIds = assessments.stream().map(FraudAssessment::getId).toList();
        Map<Long, String> rulesByAssessment = assessmentIds.isEmpty() ? Map.of() :
                fraudRuleResultRepository.findByFraudAssessment_IdInOrderByIdAsc(assessmentIds).stream().collect(
                        Collectors.groupingBy(result -> result.getFraudAssessment().getId(),
                                Collectors.mapping(FraudRuleResult::getRuleCode, Collectors.joining(", "))));
        return transactions.stream()
                .map(transaction -> {
                    FraudAssessment assessment = byTransaction.get(transaction.getId());
                    return new AdminTransactionResponse(transaction, assessment,
                            assessment == null ? null : rulesByAssessment.get(assessment.getId()));
                })
                .toList();
    }
}
