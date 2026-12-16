package com.sidhant.fraudmanagement;

import com.sidhant.fraudmanagement.enums.TransactionStatus;
import com.sidhant.fraudmanagement.repository.AdminSearchRepository;
import com.sidhant.fraudmanagement.service.PageCursor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminSearchRepositoryTests {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final JdbcTemplate underlying = mock(JdbcTemplate.class);
    private final AdminSearchRepository repository = new AdminSearchRepository(jdbc);

    @Test
    void substringSearchBindsLiteralInputAndKeepsAscendingRiskCursor() {
        when(jdbc.getJdbcTemplate()).thenReturn(underlying);
        String query = "a%_'! --";
        var cursor = new PageCursor(LocalDateTime.of(2026, 1, 1, 12, 0), 42, 180.0);
        repository.findPage(TransactionStatus.SUCCESS, query, "ASC", "DESC", cursor, 0, 26);

        var sql = ArgumentCaptor.forClass(String.class);
        var params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).query(sql.capture(), params.capture(),
                ArgumentMatchers.<RowMapper<AdminSearchRepository.Row>>any());
        assertFalse(sql.getValue().contains(query));
        assertTrue(sql.getValue().contains("search_text like :pattern escape '!'"));
        assertTrue(sql.getValue().contains("coalesce(-combined_risk, '-Infinity'::double precision)"));
        assertEquals("%a!%!_'!! --%", params.getValue().getValue("pattern"));
        assertEquals(-180.0, params.getValue().getValue("risk"));
        assertEquals("SUCCESS", params.getValue().getValue("status"));
        assertEquals(42L, params.getValue().getValue("id"));
        verify(underlying).execute("SET LOCAL plan_cache_mode = force_custom_plan");
    }

    @Test
    void exactCanonicalIdUsesEqualityWithOldestDateCursor() {
        String query = "txn-01234567-89ab-cdef-0123-456789abcdef";
        var cursor = new PageCursor(LocalDateTime.of(2026, 1, 1, 12, 0), 11, null);
        repository.findPage(null, query, "NONE", "ASC", cursor, 0, 26);

        var sql = ArgumentCaptor.forClass(String.class);
        var params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).query(sql.capture(), params.capture(),
                ArgumentMatchers.<RowMapper<AdminSearchRepository.Row>>any());
        assertTrue(sql.getValue().contains("lower(transaction_code) = :code"));
        assertTrue(sql.getValue().contains("(created_at,-transaction_pk) > (:at,-cast(:id as bigint))"));
        assertTrue(sql.getValue().contains("order by created_at asc,-transaction_pk asc"));
        assertEquals(query, params.getValue().getValue("code"));
        assertFalse(params.getValue().hasValue("risk"));
        verify(jdbc, never()).getJdbcTemplate();
    }
}
