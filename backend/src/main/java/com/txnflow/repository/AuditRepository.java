package com.txnflow.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

@Repository
public class AuditRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    public AuditRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc; this.objectMapper = objectMapper;
    }

    public void record(Long transactionId, String eventType, Map<String, ?> details) {
        record(transactionId, eventType, details, null);
    }

    public void record(Long transactionId, String eventType, Map<String, ?> details, Long actorUserId) {
        try {
            jdbc.update("INSERT INTO audit_logs (transaction_id, event_type, description, actor_user_id) VALUES (?, ?, ?, ?)",
                    transactionId, eventType, objectMapper.writeValueAsString(details), actorUserId);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize audit event", ex);
        }
    }
}
