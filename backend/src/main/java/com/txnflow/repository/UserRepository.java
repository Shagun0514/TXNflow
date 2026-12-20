package com.txnflow.repository;

import com.txnflow.model.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Statement;
import java.util.Optional;

@Repository
public class UserRepository {
    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public User create(String name, String email) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(
                    "INSERT INTO users (name, email) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, name);
            statement.setString(2, email);
            return statement;
        }, key);
        return findById(key.getKey().longValue()).orElseThrow();
    }

    public Optional<User> findById(long id) {
        return jdbc.query("SELECT user_id, name, email, created_at FROM users WHERE user_id = ?",
                (rs, row) -> new User(rs.getLong("user_id"), rs.getString("name"),
                        rs.getString("email"), rs.getTimestamp("created_at").toInstant()), id)
                .stream().findFirst();
    }
}
