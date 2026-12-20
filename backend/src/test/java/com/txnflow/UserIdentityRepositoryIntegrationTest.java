package com.txnflow;

import com.txnflow.repository.UserIdentityRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class UserIdentityRepositoryIntegrationTest {
    private static final String ISSUER = "http://127.0.0.1:8081/realms/txnflow-local";

    @Autowired JdbcTemplate jdbc;
    @Autowired UserIdentityRepository identities;
    private long userId;
    private final String subject = "CaseSensitive-" + UUID.randomUUID();

    @BeforeEach
    void createIsolatedUser() {
        String email = "phase7c-identity-" + UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO users (name, email) VALUES (?, ?)", "Phase 7C Identity Test", email);
        userId = jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
    }

    @AfterEach
    void removeOnlyTestMappingAndUser() {
        if (userId != 0) {
            jdbc.update("DELETE FROM user_identities WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM users WHERE user_id = ?", userId);
        }
    }

    @Test
    void exactPairResolvesAndSubjectCaseOrIssuerMismatchDoesNot() {
        identities.create(userId, ISSUER, subject);

        assertThat(identities.findUserId(ISSUER, subject)).contains(userId);
        assertThat(identities.findUserId(ISSUER, subject.toLowerCase())).isEmpty();
        assertThat(identities.findUserId(ISSUER + "/other", subject)).isEmpty();
        assertThatThrownBy(() -> identities.create(userId, ISSUER, subject))
                .isInstanceOf(DuplicateKeyException.class);
    }
}
