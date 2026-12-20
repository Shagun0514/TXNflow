package com.txnflow.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OpeningBalanceRepository {
    private final JdbcTemplate jdbc;
    public OpeningBalanceRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public void recordZero(long accountId, String currency) {
        jdbc.update("INSERT INTO account_opening_balances (account_id, opening_balance, currency, source) " +
                "VALUES (?, 0.0000, ?, 'ACCOUNT_CREATED')", accountId, currency);
    }
}
