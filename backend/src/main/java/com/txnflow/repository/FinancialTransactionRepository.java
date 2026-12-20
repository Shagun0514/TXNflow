package com.txnflow.repository;

import com.txnflow.model.FinancialTransaction;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Statement;
import java.util.Optional;

@Repository
public class FinancialTransactionRepository {
    private final JdbcTemplate jdbc;
    public FinancialTransactionRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public long createPending(long senderId, long receiverId, BigDecimal amount, String currency, String deviceHash) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(
                    "INSERT INTO transactions (sender_account_id, receiver_account_id, amount, currency, device_hash, " +
                            "financial_status, risk_status) VALUES (?, ?, ?, ?, ?, 'PENDING', 'NOT_ASSESSED')",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, senderId);
            statement.setLong(2, receiverId);
            statement.setBigDecimal(3, amount);
            statement.setString(4, currency);
            statement.setString(5, deviceHash);
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    public int setStatus(long transactionId, String status) {
        return jdbc.update("UPDATE transactions SET financial_status = ? WHERE transaction_id = ?", status, transactionId);
    }

    public int claimFinancialProcessing(long transactionId) {
        return jdbc.update("UPDATE transactions SET financial_status='PROCESSING' WHERE transaction_id=? " +
                        "AND financial_status='PENDING' AND risk_status IN ('ASSESSED','REVIEW_APPROVED')",
                transactionId);
    }

    public int claimRiskAssessment(long transactionId, int staleSeconds, byte[] inputHash, int maxAttempts,
                                   byte[] claimToken, String claimType) {
        return jdbc.update("UPDATE transactions SET risk_status='ASSESSING', risk_input_hash=?, " +
                        "risk_attempts=risk_attempts+1, risk_retry_after=NULL,risk_claim_token=?, " +
                        "risk_claim_type=?,risk_claim_actor_user_id=NULL WHERE transaction_id=? " +
                        "AND financial_status='PENDING' AND risk_attempts < ? AND " +
                        "(risk_status='NOT_ASSESSED' OR (risk_status='UNAVAILABLE' AND " +
                        "(risk_retry_after IS NULL OR risk_retry_after<=UTC_TIMESTAMP(6))) OR " +
                        "(risk_status='ASSESSING' AND updated_at < TIMESTAMPADD(SECOND, -?, UTC_TIMESTAMP(6))))",
                inputHash, claimToken, claimType, transactionId, maxAttempts, staleSeconds);
    }

    public int claimOperatorRecovery(long transactionId, byte[] inputHash, byte[] claimToken,
                                     long actorUserId, int staleSeconds, int maxRecoveries) {
        return jdbc.update("UPDATE transactions SET risk_status='ASSESSING',risk_attempts=risk_attempts+1, " +
                        "risk_recovery_attempts=risk_recovery_attempts+1,risk_retry_after=NULL,risk_input_hash=?, " +
                        "risk_claim_token=?,risk_claim_type='OPERATOR_RECOVERY',risk_claim_actor_user_id=? " +
                        "WHERE transaction_id=? AND financial_status='PENDING' AND risk_recovery_attempts<? " +
                        "AND (risk_status='RETRY_EXHAUSTED' OR (risk_status='ASSESSING' " +
                        "AND risk_claim_type='OPERATOR_RECOVERY' " +
                        "AND updated_at<TIMESTAMPADD(SECOND,-?,UTC_TIMESTAMP(6))))",
                inputHash, claimToken, actorUserId, transactionId, maxRecoveries, staleSeconds);
    }

    public int updateRiskClaimInputHash(long transactionId, byte[] claimToken, byte[] inputHash) {
        return jdbc.update("UPDATE transactions SET risk_input_hash=? WHERE transaction_id=? " +
                        "AND financial_status='PENDING' AND risk_status='ASSESSING' AND risk_claim_token=?",
                inputHash, transactionId, claimToken);
    }

    public int riskAttempts(long transactionId) {
        return jdbc.queryForObject("SELECT risk_attempts FROM transactions WHERE transaction_id=?", Integer.class,
                transactionId);
    }

    public int exhaustRiskRetries(long transactionId, int staleSeconds, int maxAttempts) {
        return jdbc.update("UPDATE transactions SET risk_status='RETRY_EXHAUSTED',risk_claim_token=NULL, " +
                        "risk_claim_type=NULL,risk_claim_actor_user_id=NULL WHERE transaction_id=? " +
                        "AND financial_status='PENDING' AND risk_attempts >= ? AND " +
                        "(risk_status='UNAVAILABLE' OR (risk_status='ASSESSING' AND " +
                        "updated_at < TIMESTAMPADD(SECOND, -?, UTC_TIMESTAMP(6))))",
                transactionId, maxAttempts, staleSeconds);
    }

    public int saveRiskAssessment(long transactionId, String riskStatus, java.math.BigDecimal score,
                                  String level, String metadataJson, byte[] inputHash, byte[] claimToken) {
        return jdbc.update("UPDATE transactions SET risk_status=?, risk_score=?, risk_level=?, " +
                        "risk_reason=CAST(? AS JSON), risk_retry_after=NULL,risk_claim_token=NULL, " +
                        "risk_claim_type=NULL,risk_claim_actor_user_id=NULL WHERE transaction_id=? " +
                        "AND financial_status='PENDING' AND risk_status='ASSESSING' AND risk_input_hash=? " +
                        "AND risk_claim_token=?",
                riskStatus, score, level, metadataJson, transactionId, inputHash, claimToken);
    }

    public int markRiskUnavailable(long transactionId, String metadataJson, byte[] inputHash,
                                   boolean exhausted, byte[] claimToken) {
        return jdbc.update("UPDATE transactions SET risk_status=?, risk_score=NULL, risk_level=NULL, " +
                        "risk_reason=CAST(? AS JSON), risk_retry_after=NULL,risk_claim_token=NULL, " +
                        "risk_claim_type=NULL,risk_claim_actor_user_id=NULL WHERE transaction_id=? " +
                        "AND financial_status='PENDING' AND risk_status='ASSESSING' AND risk_input_hash=? " +
                        "AND risk_claim_token=?",
                exhausted ? "RETRY_EXHAUSTED" : "UNAVAILABLE", metadataJson, transactionId, inputHash, claimToken);
    }

    public int scheduleRiskRetry(long transactionId, String metadataJson, byte[] inputHash,
                                 long delayMillis, int maxAttempts, byte[] claimToken) {
        return jdbc.update("UPDATE transactions SET risk_status=IF(risk_attempts>=?,'RETRY_EXHAUSTED','UNAVAILABLE'), " +
                        "risk_score=NULL, risk_level=NULL, risk_reason=CAST(? AS JSON), " +
                        "risk_retry_after=IF(risk_attempts>=?,NULL,TIMESTAMPADD(MICROSECOND,?,UTC_TIMESTAMP(6))) " +
                        ",risk_claim_token=NULL,risk_claim_type=NULL,risk_claim_actor_user_id=NULL " +
                        "WHERE transaction_id=? AND financial_status='PENDING' AND risk_status='ASSESSING' " +
                        "AND risk_input_hash=? AND risk_claim_token=?", maxAttempts, metadataJson, maxAttempts,
                Math.max(1, delayMillis) * 1000, transactionId, inputHash, claimToken);
    }

    public java.util.List<Long> dueRiskRetries(int limit) {
        return jdbc.query("SELECT transaction_id FROM transactions WHERE financial_status='PENDING' " +
                        "AND risk_status='UNAVAILABLE' AND risk_retry_after<=UTC_TIMESTAMP(6) " +
                        "AND risk_attempts<3 ORDER BY risk_retry_after, transaction_id LIMIT ?",
                (rs, row) -> rs.getLong(1), limit);
    }

    public int claimDueRiskRetry(long transactionId, byte[] inputHash, byte[] claimToken) {
        return jdbc.update("UPDATE transactions SET risk_status='ASSESSING',risk_attempts=risk_attempts+1, " +
                        "risk_retry_after=NULL,risk_input_hash=?,risk_claim_token=?,risk_claim_type='SCHEDULED_RETRY', " +
                        "risk_claim_actor_user_id=NULL WHERE transaction_id=? AND financial_status='PENDING' " +
                        "AND risk_status='UNAVAILABLE' AND risk_retry_after<=UTC_TIMESTAMP(6) AND risk_attempts<3",
                inputHash, claimToken, transactionId);
    }

    public int recoveryAttempts(long transactionId) {
        return jdbc.queryForObject("SELECT risk_recovery_attempts FROM transactions WHERE transaction_id=?",
                Integer.class, transactionId);
    }

    public Optional<String> deviceHash(long transactionId) {
        java.util.List<String> values = jdbc.query("SELECT device_hash FROM transactions WHERE transaction_id=?",
                (rs, row) -> rs.getString(1), transactionId);
        return values.isEmpty() ? Optional.empty() : Optional.ofNullable(values.get(0));
    }

    public java.util.List<FinancialTransaction> pendingReviews(int limit) {
        return jdbc.query("SELECT transaction_id, sender_account_id, receiver_account_id, amount, currency, " +
                        "financial_status, risk_status, risk_score, risk_level, risk_reason, created_at " +
                        "FROM transactions WHERE financial_status='PENDING' AND risk_status='PENDING_REVIEW' " +
                        "ORDER BY created_at, transaction_id LIMIT ?", this::mapTransaction, limit);
    }

    public int resolveReview(long transactionId, String decision) {
        return jdbc.update("UPDATE transactions SET risk_status=? WHERE transaction_id=? " +
                        "AND financial_status='PENDING' AND risk_status='PENDING_REVIEW'",
                decision.equals("APPROVED") ? "REVIEW_APPROVED" : "REVIEW_REJECTED", transactionId);
    }

    private FinancialTransaction mapTransaction(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new FinancialTransaction(rs.getLong("transaction_id"), rs.getLong("sender_account_id"),
                rs.getLong("receiver_account_id"), rs.getBigDecimal("amount"), rs.getString("currency"),
                rs.getString("financial_status"), rs.getString("risk_status"), rs.getBigDecimal("risk_score"),
                rs.getString("risk_level"), rs.getString("risk_reason"), rs.getTimestamp("created_at").toInstant());
    }

    public java.util.List<BehaviorRow> recentTransactions(long senderId, long excludedTransactionId,
                                                           java.time.Instant before) {
        return jdbc.query("SELECT amount, receiver_account_id, financial_status, created_at, device_hash " +
                        "FROM transactions WHERE sender_account_id=? AND transaction_id<>? " +
                        "AND (created_at < ? OR (created_at = ? AND transaction_id < ?)) " +
                        "ORDER BY created_at DESC, transaction_id DESC",
                (rs, row) -> new BehaviorRow(rs.getBigDecimal("amount"), rs.getLong("receiver_account_id"),
                        rs.getString("financial_status"), rs.getTimestamp("created_at").toInstant(),
                        rs.getString("device_hash")),
                senderId, excludedTransactionId, java.sql.Timestamp.from(before),
                java.sql.Timestamp.from(before), excludedTransactionId);
    }

    public Optional<FinancialTransaction> find(long id) {
        return jdbc.query("SELECT transaction_id, sender_account_id, receiver_account_id, amount, currency, " +
                        "financial_status, risk_status, risk_score, risk_level, risk_reason, created_at " +
                        "FROM transactions WHERE transaction_id = ?",
                this::mapTransaction, id)
                .stream().findFirst();
    }

    public Optional<FinancialTransaction> findOwnedByParticipant(long id, long userId) {
        return jdbc.query("SELECT t.transaction_id, t.sender_account_id, t.receiver_account_id, t.amount, t.currency, " +
                        "t.financial_status, t.risk_status, t.risk_score, t.risk_level, t.risk_reason, t.created_at " +
                        "FROM transactions t WHERE t.transaction_id = ? AND EXISTS (" +
                        "SELECT 1 FROM accounts a WHERE a.user_id = ? AND " +
                        "(a.account_id = t.sender_account_id OR a.account_id = t.receiver_account_id))",
                this::mapTransaction, id, userId).stream().findFirst();
    }

    public record BehaviorRow(java.math.BigDecimal amount, long receiverAccountId, String financialStatus,
                              java.time.Instant createdAt, String deviceHash) { }
}
