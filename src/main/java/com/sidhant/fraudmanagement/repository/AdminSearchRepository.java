package com.sidhant.fraudmanagement.repository;

import com.sidhant.fraudmanagement.dto.response.AdminTransactionSummary;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.service.PageCursor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;

/** Reads the transactionally maintained projection; all caller input is bound. */
@Repository
public class AdminSearchRepository {
    private final NamedParameterJdbcTemplate jdbc;
    public AdminSearchRepository(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }
    public record Row(long id, LocalDateTime createdAt, Double combinedRisk) {
        public PageCursor cursor() { return new PageCursor(createdAt, id, combinedRisk); }
    }
    public List<Row> findPage(TransactionStatus status, String search, String riskSort, String dateSort,
                              PageCursor cursor, int offset, int limit) {
        var params = new MapSqlParameterSource().addValue("limit", limit).addValue("offset", offset);
        var sql = new StringBuilder("select transaction_pk,created_at,combined_risk from frm_admin_search where true");
        if (status != null) {
            sql.append(" and status = :status");
            params.addValue("status", status.name());
        }
        if (!search.isEmpty()) {
            if (search.matches("txn-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
                sql.append(" and lower(transaction_code) = :code");
                params.addValue("code", search);
            } else {
                // PostgreSQL's generic prepared plan cannot see the selectivity of
                // the search term and may scan the whole ordered index. Scope a
                // parameter-sensitive plan to this read-only service transaction.
                jdbc.getJdbcTemplate().execute("SET LOCAL plan_cache_mode = force_custom_plan");
                sql.append(" and search_text like :pattern escape '!'");
                params.addValue("pattern", "%" + search.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
            }
        }
        boolean riskOrder = !"NONE".equals(riskSort);
        boolean oldest = !riskOrder && "ASC".equals(dateSort);
        // Normalize both risk orders into descending keys. This gives the index
        // a single tuple boundary for keyset seeks, including null scores.
        String riskKey = "ASC".equals(riskSort)
                ? "coalesce(-combined_risk, '-Infinity'::double precision)"
                : "coalesce(combined_risk, '-Infinity'::double precision)";
        if (cursor != null) {
            params.addValue("at", cursor.createdAt()).addValue("id", cursor.id());
            if (riskOrder) {
                double boundary = cursor.risk() == null ? Double.NEGATIVE_INFINITY
                        : "ASC".equals(riskSort) ? -cursor.risk() : cursor.risk();
                params.addValue("risk", boundary);
                sql.append(" and (").append(riskKey)
                        .append(",created_at,transaction_pk) < (:risk,:at,:id)");
            } else if (oldest) {
                sql.append(" and (created_at,-transaction_pk) > (:at,-cast(:id as bigint))");
            } else {
                sql.append(" and (created_at,transaction_pk) < (:at,:id)");
            }
        }
        sql.append(" order by ");
        if (riskOrder) sql.append(riskKey).append(" desc,");
        sql.append(oldest ? "created_at asc,-transaction_pk asc" : "created_at desc,transaction_pk desc")
                .append(" limit :limit offset :offset");
        return jdbc.query(sql.toString(), params, (rs, index) -> new Row(
                rs.getLong("transaction_pk"), rs.getObject("created_at", LocalDateTime.class),
                rs.getObject("combined_risk", Double.class)));
    }
    public AdminTransactionSummary summarize() {
        return jdbc.queryForObject("""
                select count(*) total,
                    count(*) filter(where status='SUCCESS') successful,
                    count(*) filter(where status='FAILED') failed,
                    count(*) filter(where status='BLOCKED') blocked,
                    count(*) filter(where combined_risk >= :threshold) high_risk
                from frm_admin_search
                """, new MapSqlParameterSource("threshold", TransactionStatus.CHALLENGE_THRESHOLD),
                (rs, index) -> new AdminTransactionSummary(rs.getLong("total"), rs.getLong("successful"),
                        rs.getLong("failed"), rs.getLong("blocked"), rs.getLong("high_risk")));
    }
}
