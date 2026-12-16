package com.sidhant.fraudmanagement.repository;

import com.sidhant.fraudmanagement.dto.response.AdminTransactionSummary;
import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.service.PageCursor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;

/** Reads the transactionally maintained projection; all caller input is bound. */
@Repository
public class AdminSearchRepository {
    private static final Pattern CANONICAL_ID = Pattern.compile(
            "txn-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final String RISK_ASC = "coalesce(-combined_risk, '-Infinity'::double precision)";
    private static final String RISK_DESC = "coalesce(combined_risk, '-Infinity'::double precision)";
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
        appendSearchFilter(sql, params, search);
        var order = SearchOrder.of(riskSort, dateSort);
        appendCursor(sql, params, cursor, order);
        sql.append(" order by ").append(order.orderBy()).append(" limit :limit offset :offset");
        return jdbc.query(sql.toString(), params, (rs, index) -> new Row(
                rs.getLong("transaction_pk"), rs.getObject("created_at", LocalDateTime.class),
                rs.getObject("combined_risk", Double.class)));
    }

    private void appendSearchFilter(StringBuilder sql, MapSqlParameterSource params, String search) {
        if (search.isEmpty()) {
            return;
        }
        if (CANONICAL_ID.matcher(search).matches()) {
            sql.append(" and lower(transaction_code) = :code");
            params.addValue("code", search);
            return;
        }
        // A custom plan can account for the selectivity of a rare or frequent search term.
        jdbc.getJdbcTemplate().execute("SET LOCAL plan_cache_mode = force_custom_plan");
        sql.append(" and search_text like :pattern escape '!'");
        params.addValue("pattern", "%" + search.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
    }

    private static void appendCursor(StringBuilder sql, MapSqlParameterSource params,
                                     PageCursor cursor, SearchOrder order) {
        if (cursor == null) {
            return;
        }
        params.addValue("at", cursor.createdAt()).addValue("id", cursor.id());
        if (order.riskOrder()) {
            params.addValue("risk", order.riskBoundary(cursor.risk()));
            sql.append(" and (").append(order.riskKey())
                    .append(",created_at,transaction_pk) < (:risk,:at,:id)");
        } else if (order.oldest()) {
            sql.append(" and (created_at,-transaction_pk) > (:at,-cast(:id as bigint))");
        } else {
            sql.append(" and (created_at,transaction_pk) < (:at,:id)");
        }
    }

    /** SQL fragments are selected from constants, not copied from caller input. */
    private record SearchOrder(boolean riskOrder, boolean ascendingRisk, boolean oldest) {
        static SearchOrder of(String riskSort, String dateSort) {
            boolean risk = !"NONE".equals(riskSort);
            return new SearchOrder(risk, "ASC".equals(riskSort), !risk && "ASC".equals(dateSort));
        }

        String riskKey() {
            // Normalize both risk orders into descending keys, including null scores.
            return ascendingRisk ? RISK_ASC : RISK_DESC;
        }

        double riskBoundary(Double risk) {
            if (risk == null) {
                return Double.NEGATIVE_INFINITY;
            }
            return ascendingRisk ? -risk : risk;
        }

        String orderBy() {
            String dateOrder = oldest ? "created_at asc,-transaction_pk asc" : "created_at desc,transaction_pk desc";
            return riskOrder ? riskKey() + " desc," + dateOrder : dateOrder;
        }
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
