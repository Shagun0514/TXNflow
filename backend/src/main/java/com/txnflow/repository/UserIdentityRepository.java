package com.txnflow.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class UserIdentityRepository {
    private final JdbcTemplate jdbc;

    public UserIdentityRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<Long> findUserId(String issuer, String subject) {
        return jdbc.query("SELECT user_id FROM user_identities WHERE issuer = ? AND subject = ?",
                (rs, row) -> rs.getLong("user_id"), issuer, subject).stream().findFirst();
    }

    public void create(long userId, String issuer, String subject) {
        jdbc.update("INSERT INTO user_identities (user_id, issuer, subject) VALUES (?, ?, ?)",
                userId, issuer, subject);
    }
}
