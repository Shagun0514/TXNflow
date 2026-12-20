package com.txnflow.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;

@Repository
public class LedgerRepository {
    private final JdbcTemplate jdbc;
    public LedgerRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void post(long transactionId, long accountId, String entryType, BigDecimal amount, String currency) {
        jdbc.update("INSERT INTO ledger_entries (transaction_id, account_id, entry_type, amount, currency) " +
                        "VALUES (?, ?, ?, ?, ?)", transactionId, accountId, entryType, amount, currency);
    }
}
