package com.txnflow.controller;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class HealthController {
    private static final int REQUIRED_TABLE_COUNT = 11;
    private static final int REQUIRED_COLUMN_COUNT = 13;
    private final JdbcTemplate jdbc;
    public HealthController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping("/api/health")
    public ResponseEntity<Map<String, String>> health() {
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            boolean schemaReady = requiredSchemaPresent();
            Map<String, String> body = Map.of("status", schemaReady ? "UP" : "DOWN",
                    "database", "UP", "schema", schemaReady ? "UP" : "DOWN");
            return schemaReady ? ResponseEntity.ok(body)
                    : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
        } catch (DataAccessException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("status", "DOWN", "database", "DOWN", "schema", "DOWN"));
        }
    }

    private boolean requiredSchemaPresent() {
        Integer tableCount = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables " +
                "WHERE table_schema=DATABASE() AND table_name IN (" +
                "'users','accounts','account_opening_balances','transactions','ledger_entries'," +
                "'balance_adjustments','audit_logs','idempotency_keys','risk_review_history'," +
                "'risk_assessment_attempts','user_identities')", Integer.class);
        if (tableCount == null || tableCount != REQUIRED_TABLE_COUNT) return false;

        Integer columnCount = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE " +
                "table_schema=DATABASE() AND ((table_name='transactions' AND column_name IN " +
                "('device_hash','risk_input_hash','risk_attempts','risk_retry_after','risk_recovery_attempts'," +
                "'risk_claim_token','risk_claim_type','risk_claim_actor_user_id')) OR " +
                "(table_name='audit_logs' AND column_name='actor_user_id') OR " +
                "(table_name='balance_adjustments' AND column_name='actor_user_id') OR " +
                "(table_name='risk_review_history' AND column_name='actor_user_id') OR " +
                "(table_name='risk_assessment_attempts' AND column_name IN ('attempt_type','actor_user_id')))", Integer.class);
        if (columnCount == null || columnCount != REQUIRED_COLUMN_COUNT) return false;

        java.util.List<String> riskStatusChecks = jdbc.query("SELECT check_clause FROM " +
                        "information_schema.check_constraints WHERE constraint_schema=DATABASE() " +
                        "AND constraint_name='ck_transactions_risk_status'",
                (rs, row) -> rs.getString(1));
        if (riskStatusChecks.size() != 1) return false;
        String clause = riskStatusChecks.get(0).toUpperCase(java.util.Locale.ROOT);
        if (!(clause.contains("REVIEW_APPROVED") && clause.contains("REVIEW_REJECTED") &&
                clause.contains("RETRY_EXHAUSTED"))) return false;
        Integer v007 = jdbc.queryForObject("SELECT COUNT(*) FROM schema_migrations WHERE version='V007'", Integer.class);
        return v007 != null && v007 == 1;
    }
}
