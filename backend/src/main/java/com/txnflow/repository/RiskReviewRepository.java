package com.txnflow.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.Map;

@Repository
public class RiskReviewRepository {
    private final JdbcTemplate jdbc;
    public RiskReviewRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void record(long transactionId, long actorUserId, String decision, String note) {
        jdbc.update("INSERT INTO risk_review_history (transaction_id, reviewer, decision, note, actor_user_id) " +
                        "VALUES (?,?,?,?,?)", transactionId, Long.toString(actorUserId), decision, note, actorUserId);
    }

    public java.util.List<Map<String, Object>> history(long transactionId) {
        return jdbc.queryForList("SELECT review_id AS reviewId, transaction_id AS transactionId, reviewer, " +
                "decision, note, actor_user_id AS actorUserId, created_at AS createdAt " +
                "FROM risk_review_history WHERE transaction_id=? " +
                "ORDER BY review_id", transactionId);
    }

    public void recordAttempt(long transactionId, String attemptType, Long actorUserId,
                              String outcome, long latencyMs) {
        jdbc.update("INSERT INTO risk_assessment_attempts " +
                        "(transaction_id,attempt_type,actor_user_id,outcome,latency_ms) VALUES (?,?,?,?,?)",
                transactionId, attemptType, actorUserId, outcome,
                Math.max(0, Math.min(Integer.MAX_VALUE, latencyMs)));
    }

    public Map<String, Object> metrics() {
        return jdbc.queryForMap("SELECT " +
                "(SELECT COUNT(*) FROM risk_assessment_attempts) AS riskAttempts, " +
                "(SELECT COALESCE(AVG(latency_ms),0) FROM risk_assessment_attempts) AS averageLatencyMs, " +
                "(SELECT COUNT(*) FROM risk_assessment_attempts WHERE outcome='FAILURE') AS riskFailures, " +
                "(SELECT COUNT(*) FROM transactions WHERE risk_status='PENDING_REVIEW' AND financial_status='PENDING') AS pendingReviews, " +
                "(SELECT COUNT(*) FROM transactions WHERE risk_status='RETRY_EXHAUSTED') AS exhaustedRetries, " +
                "(SELECT COUNT(*) FROM transactions WHERE risk_level='LOW') AS lowRisk, " +
                "(SELECT COUNT(*) FROM transactions WHERE risk_level='MEDIUM') AS mediumRisk, " +
                "(SELECT COUNT(*) FROM transactions WHERE risk_level='HIGH') AS highRisk");
    }

    public java.util.List<Map<String, Object>> retryQueue(int limit, int staleSeconds) {
        return jdbc.query("SELECT transaction_id AS transactionId, risk_status AS riskStatus, " +
                        "risk_attempts AS attempts, risk_recovery_attempts AS recoveryAttempts, " +
                        "GREATEST(0,3-risk_recovery_attempts) AS recoveriesRemaining, " +
                        "IF(risk_recovery_attempts<3 AND (risk_status='RETRY_EXHAUSTED' OR " +
                        "(risk_status='ASSESSING' AND risk_claim_type='OPERATOR_RECOVERY' AND " +
                        "updated_at<TIMESTAMPADD(SECOND,-?,UTC_TIMESTAMP(6)))),1,0) AS recoveryAvailable, " +
                        "risk_retry_after AS nextAttemptAt, created_at AS createdAt " +
                        "FROM transactions WHERE financial_status='PENDING' AND " +
                        "(risk_status IN ('UNAVAILABLE','RETRY_EXHAUSTED') OR " +
                        "(risk_status='ASSESSING' AND risk_claim_type='OPERATOR_RECOVERY' AND " +
                        "updated_at<TIMESTAMPADD(SECOND,-?,UTC_TIMESTAMP(6)))) " +
                        "ORDER BY COALESCE(risk_retry_after,created_at),transaction_id LIMIT ?",
                (rs, row) -> {
                    java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
                    item.put("transactionId", rs.getLong("transactionId"));
                    item.put("riskStatus", rs.getString("riskStatus"));
                    item.put("attempts", rs.getInt("attempts"));
                    item.put("recoveryAttempts", rs.getInt("recoveryAttempts"));
                    item.put("recoveriesRemaining", rs.getInt("recoveriesRemaining"));
                    item.put("recoveryAvailable", rs.getBoolean("recoveryAvailable"));
                    item.put("nextAttemptAt", rs.getTimestamp("nextAttemptAt") == null
                            ? null : rs.getTimestamp("nextAttemptAt").toInstant());
                    item.put("createdAt", rs.getTimestamp("createdAt").toInstant());
                    return item;
                }, staleSeconds, staleSeconds, limit);
    }

    public java.util.List<Map<String, Object>> attempts(long transactionId) {
        return jdbc.queryForList("SELECT attempt_id AS attemptId,transaction_id AS transactionId, " +
                        "attempt_type AS attemptType,actor_user_id AS actorUserId,outcome,latency_ms AS latencyMs, " +
                        "created_at AS createdAt FROM risk_assessment_attempts WHERE transaction_id=? " +
                        "ORDER BY attempt_id", transactionId);
    }
}
