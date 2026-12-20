package com.txnflow.repository;

import com.txnflow.model.IdempotencyRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class IdempotencyRepository {
    private final JdbcTemplate jdbc;
    public IdempotencyRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void create(String key, long transactionId, byte[] hash) {
        jdbc.update("INSERT INTO idempotency_keys (idempotency_key, transaction_id, request_hash, status) " +
                "VALUES (?, ?, ?, 'PENDING')", key, transactionId, hash);
    }

    public int setStatus(String key, String status) {
        return jdbc.update("UPDATE idempotency_keys SET status = ? WHERE idempotency_key = ?", status, key);
    }

    public Optional<IdempotencyRecord> find(String key) {
        return jdbc.query("SELECT idempotency_key, request_hash, transaction_id, status " +
                        "FROM idempotency_keys WHERE idempotency_key = ?",
                (rs, row) -> new IdempotencyRecord(rs.getString("idempotency_key"),
                        rs.getBytes("request_hash"), rs.getLong("transaction_id"), rs.getString("status")), key)
                .stream().findFirst();
    }

    public Optional<String> keyForTransaction(long transactionId) {
        return jdbc.query("SELECT idempotency_key FROM idempotency_keys WHERE transaction_id=?",
                rs -> rs.next() ? Optional.of(rs.getString(1)) : Optional.empty(), transactionId);
    }
}
