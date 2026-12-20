package com.txnflow.repository;

import com.txnflow.model.Account;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Statement;
import java.util.Optional;

@Repository
public class AccountRepository {
    private final JdbcTemplate jdbc;

    public AccountRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Account create(long userId, String currency) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(
                    "INSERT INTO accounts (user_id, currency) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            statement.setString(2, currency);
            return statement;
        }, key);
        return findById(key.getKey().longValue()).orElseThrow();
    }

    public Optional<Account> findById(long id) {
        return jdbc.query(SELECT_ACCOUNT + " WHERE account_id = ?", AccountRepository::mapAccount, id)
                .stream().findFirst();
    }

    public Optional<Account> findOwnedById(long id, long userId) {
        return jdbc.query(SELECT_ACCOUNT + " WHERE account_id = ? AND user_id = ?",
                AccountRepository::mapAccount, id, userId).stream().findFirst();
    }

    public Optional<Account> lockById(long id) {
        return jdbc.query(SELECT_ACCOUNT + " WHERE account_id = ? FOR UPDATE", AccountRepository::mapAccount, id)
                .stream().findFirst();
    }

    public int updateBalance(long id, java.math.BigDecimal balance) {
        return jdbc.update("UPDATE accounts SET balance = ?, version = version + 1 WHERE account_id = ?",
                balance, id);
    }

    private static final String SELECT_ACCOUNT = "SELECT account_id, user_id, balance, currency, status, version, created_at FROM accounts";

    private static Account mapAccount(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Account(rs.getLong("account_id"), rs.getLong("user_id"), rs.getBigDecimal("balance"),
                rs.getString("currency"), rs.getString("status"), rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant());
    }
}
