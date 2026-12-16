package com.sidhant.fraudmanagement.repository;

import com.sidhant.fraudmanagement.entity.Transaction;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import jakarta.persistence.LockModeType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.sidhant.fraudmanagement.dto.response.AdminTransactionSummary;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    long countByUserIdAndCreatedAtAfter(
            Long userId,
            LocalDateTime time
    );

    long countByUserIdAndStatusAndCreatedAtAfter(
            Long userId,
            TransactionStatus status,
            LocalDateTime time
    );

    Slice<Transaction> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);

    @Transactional(readOnly = true)
    List<Transaction> findTop20ByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    @EntityGraph(attributePaths = "user")
    Slice<Transaction> findAllBy(Pageable pageable);

    @EntityGraph(attributePaths = "user")
    Slice<Transaction> findByStatus(TransactionStatus status, Pageable pageable);

    @EntityGraph(attributePaths = "user")
    List<Transaction> findByIdIn(java.util.Collection<Long> ids);

    @Query(value = """
            select * from transactions where user_id = :userId
            and (created_at,id) < (:at,:id)
            order by created_at desc,id desc limit 26
            """, nativeQuery = true)
    List<Transaction> findHistoryAfter(@Param("userId") Long userId,
                                       @Param("at") LocalDateTime at, @Param("id") long id);

    @Query("""
            select new com.sidhant.fraudmanagement.dto.response.AdminTransactionSummary(
                count(t),
                count(case when t.status = com.sidhant.fraudmanagement.enums.TransactionStatus.SUCCESS then 1 end),
                count(case when t.status = com.sidhant.fraudmanagement.enums.TransactionStatus.FAILED then 1 end),
                count(case when t.status = com.sidhant.fraudmanagement.enums.TransactionStatus.BLOCKED then 1 end),
                count(case when a.combinedRisk >= :challengeThreshold then 1 end)
            )
            from Transaction t left join FraudAssessment a on a.transaction = t
            """)
    AdminTransactionSummary summarizeForAdmin(@Param("challengeThreshold") double challengeThreshold);

    Optional<Transaction> findTopByUserIdOrderByCreatedAtDesc(Long userId);

    boolean existsByUserIdAndIdempotencyKey(Long userId, UUID idempotencyKey);

    Optional<Transaction> findByUserIdAndIdempotencyKey(Long userId, UUID idempotencyKey);

    interface ExpiryCandidate {
        String getTransactionId();
        Long getUserId();
    }

    @Query("""
            select t.transactionId as transactionId, t.user.id as userId
            from Transaction t where t.status = :status and t.createdAt <= :cutoff
            order by t.createdAt, t.id
            """)
    List<ExpiryCandidate> findExpiryCandidates(@Param("status") TransactionStatus status,
                                                @Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Transaction> findByTransactionIdAndUserId(String transactionId, Long userId);
}
