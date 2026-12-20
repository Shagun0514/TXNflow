package com.txnflow.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;

@Repository
public class BalanceAdjustmentRepository {
    private final JdbcTemplate jdbc;
    public BalanceAdjustmentRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public void create(long accountId, String type, BigDecimal amount, String currency, long actorUserId) {
        jdbc.update("INSERT INTO balance_adjustments (account_id, adjustment_type, amount, currency, actor, actor_user_id) " +
                        "VALUES (?, ?, ?, ?, ?, ?)", accountId, type, amount, currency,
                Long.toString(actorUserId), actorUserId);
    }
}
