package com.socialapp.moderation.config;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportsTargetTypeConstraintSynchronizerTest {

    @Test
    void synchronize_skipsNonPostgresDatabases() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.execute(ArgumentMatchers.<ConnectionCallback<String>>any())).thenReturn("H2");

        new ReportsTargetTypeConstraintSynchronizer(jdbc, "").synchronize();

        verify(jdbc, never()).execute(anyString());
    }

    @Test
    void synchronize_skipsWhenReportsTableDoesNotExist() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.execute(ArgumentMatchers.<ConnectionCallback<String>>any())).thenReturn("PostgreSQL");
        when(jdbc.queryForObject(contains("information_schema.tables"), eq(Integer.class), eq("sma_moderation")))
                .thenReturn(0);

        new ReportsTargetTypeConstraintSynchronizer(jdbc, "sma_moderation").synchronize();

        verify(jdbc, never()).execute(anyString());
    }

    @Test
    void synchronize_skipsAlterWhenConstraintAlreadyContainsFanpagePromotion() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.execute(ArgumentMatchers.<ConnectionCallback<String>>any())).thenReturn("PostgreSQL");
        when(jdbc.queryForObject("select current_schema()", String.class)).thenReturn("public");
        when(jdbc.queryForObject(contains("information_schema.tables"), eq(Integer.class), eq("public")))
                .thenReturn(1);
        when(jdbc.query(contains("pg_constraint"), ArgumentMatchers.<RowMapper<ReportsTargetTypeConstraintSynchronizer.CheckConstraint>>any(), eq("public")))
                .thenReturn(List.of(new ReportsTargetTypeConstraintSynchronizer.CheckConstraint(
                        "reports_target_type_check",
                        "CHECK ((target_type)::text = ANY ((ARRAY['POST'::character varying, 'COMMENT'::character varying, 'REEL'::character varying, 'STORY'::character varying, 'USER'::character varying, 'GROUP'::character varying, 'FANPAGE'::character varying, 'FANPAGE_PROMOTION'::character varying])::text[]))")));

        new ReportsTargetTypeConstraintSynchronizer(jdbc, "").synchronize();

        verify(jdbc, never()).execute(anyString());
    }

    @Test
    void synchronize_replacesOutdatedConstraintMissingFanpagePromotion() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.execute(ArgumentMatchers.<ConnectionCallback<String>>any())).thenReturn("PostgreSQL");
        when(jdbc.queryForObject(contains("information_schema.tables"), eq(Integer.class), eq("sma_moderation")))
                .thenReturn(1);
        when(jdbc.query(contains("pg_constraint"), ArgumentMatchers.<RowMapper<ReportsTargetTypeConstraintSynchronizer.CheckConstraint>>any(), eq("sma_moderation")))
                .thenReturn(List.of(new ReportsTargetTypeConstraintSynchronizer.CheckConstraint(
                        "reports_target_type_check",
                        "CHECK (target_type IN ('POST','COMMENT','REEL','STORY','USER','GROUP','FANPAGE'))")));

        new ReportsTargetTypeConstraintSynchronizer(jdbc, "sma_moderation").synchronize();

        verify(jdbc).execute("alter table \"sma_moderation\".reports drop constraint if exists \"reports_target_type_check\"");
        verify(jdbc).execute(contains("add constraint reports_target_type_check check (target_type in ("));
        assertThat(ReportsTargetTypeConstraintSynchronizer.allowedSqlLiterals()).contains("'FANPAGE_PROMOTION'");
    }
}
