package com.txnflow;

import com.txnflow.dto.BalanceAdjustmentRequest;
import com.txnflow.dto.TransferRequest;
import com.txnflow.exception.AccountInactiveException;
import com.txnflow.exception.AccountNotFoundException;
import com.txnflow.exception.IdempotencyConflictException;
import com.txnflow.exception.InsufficientBalanceException;
import com.txnflow.exception.InvalidAmountException;
import com.txnflow.exception.OperatorAuthorizationException;
import com.txnflow.exception.SelfTransferException;
import com.txnflow.exception.TransactionFailedException;
import com.txnflow.exception.UnsupportedCurrencyException;
import com.txnflow.model.TransferResult;
import com.txnflow.service.BalanceAdjustmentService;
import com.txnflow.service.TransferFaultProbe;
import com.txnflow.service.TransferService;
import com.txnflow.repository.RiskReviewRepository;
import com.txnflow.risk.RiskScoringClient;
import com.txnflow.risk.RiskScoreResponse;
import com.txnflow.risk.RiskServiceUnavailableException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "txnflow.risk.retry-poll-ms=3600000")
@AutoConfigureMockMvc
class TransferIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired TransferService transfers;
    @Autowired RiskReviewRepository riskReviews;
    @Autowired BalanceAdjustmentService adjustments;
    @Autowired ObjectMapper objectMapper;
    @Autowired MockMvc mvc;
    @MockitoBean TransferFaultProbe faultProbe;
    @MockitoBean RiskScoringClient riskClient;

    private long userId;
    private long senderId;
    private long receiverId;
    private String testEmail;

    @BeforeEach
    void createIsolatedAccounts() {
        when(riskClient.assess(any())).thenReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.05"), "LOW", "PROCEED", "test-model-v1",
                java.util.List.of("test_signal"), "UNCALIBRATED_MODEL_SCORE"));
        testEmail = "phase3-" + UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO users (name,email) VALUES (?,?)", "Phase 3 Test", testEmail);
        userId = jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, testEmail);
        senderId = insertAccount("100.0000", "ACTIVE");
        receiverId = insertAccount("40.0000", "ACTIVE");
    }

    @AfterEach
    void removeOnlyTestRows() {
        if (senderId == 0 || receiverId == 0) return;
        jdbc.update("DELETE FROM audit_logs WHERE transaction_id IN " +
                "(SELECT transaction_id FROM transactions WHERE sender_account_id IN (?,?) OR receiver_account_id IN (?,?)) " +
                "OR JSON_UNQUOTE(JSON_EXTRACT(description, '$.accountId')) IN (?,?)",
                senderId, receiverId, senderId, receiverId, String.valueOf(senderId), String.valueOf(receiverId));
        jdbc.update("DELETE FROM ledger_entries WHERE transaction_id IN " +
                "(SELECT transaction_id FROM transactions WHERE sender_account_id IN (?,?) OR receiver_account_id IN (?,?))",
                senderId, receiverId, senderId, receiverId);
        jdbc.update("DELETE FROM risk_review_history WHERE transaction_id IN " +
                "(SELECT transaction_id FROM transactions WHERE sender_account_id IN (?,?) OR receiver_account_id IN (?,?))",
                senderId, receiverId, senderId, receiverId);
        jdbc.update("DELETE FROM risk_assessment_attempts WHERE transaction_id IN " +
                "(SELECT transaction_id FROM transactions WHERE sender_account_id IN (?,?) OR receiver_account_id IN (?,?))",
                senderId, receiverId, senderId, receiverId);
        jdbc.update("DELETE FROM idempotency_keys WHERE transaction_id IN " +
                "(SELECT transaction_id FROM transactions WHERE sender_account_id IN (?,?) OR receiver_account_id IN (?,?))",
                senderId, receiverId, senderId, receiverId);
        jdbc.update("DELETE FROM transactions WHERE sender_account_id IN (?,?) OR receiver_account_id IN (?,?)",
                senderId, receiverId, senderId, receiverId);
        jdbc.update("DELETE FROM balance_adjustments WHERE account_id IN (?,?)", senderId, receiverId);
        jdbc.update("DELETE FROM account_opening_balances WHERE account_id IN (?,?)", senderId, receiverId);
        jdbc.update("DELETE FROM accounts WHERE account_id IN (?,?)", senderId, receiverId);
        jdbc.update("DELETE FROM users WHERE user_id = ?", userId);
    }

    @Test
    void successfulTransferCommitsBothBalancesLedgerLifecycleAndAudit() {
        TransferResult result = transfers.transfer(userId, "success-" + UUID.randomUUID(),
                request(senderId, receiverId, "25.00", "INR"));

        assertThat(result.transaction().financialStatus()).isEqualTo("SUCCESS");
        assertThat(balance(senderId)).isEqualByComparingTo("75.0000");
        assertThat(balance(receiverId)).isEqualByComparingTo("65.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id = ?",
                Integer.class, result.transaction().transactionId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT SUM(amount) FROM ledger_entries WHERE transaction_id = ? AND entry_type='DEBIT'",
                BigDecimal.class, result.transaction().transactionId())).isEqualByComparingTo("25.0000");
        assertThat(jdbc.queryForObject("SELECT SUM(amount) FROM ledger_entries WHERE transaction_id = ? AND entry_type='CREDIT'",
                BigDecimal.class, result.transaction().transactionId())).isEqualByComparingTo("25.0000");
        assertThat(reconciledBalance(senderId)).isEqualByComparingTo(balance(senderId));
        assertThat(reconciledBalance(receiverId)).isEqualByComparingTo(balance(receiverId));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE transaction_id = ? AND event_type='TRANSFER_SUCCEEDED'",
                Integer.class, result.transaction().transactionId())).isEqualTo(1);
    }

    @Test
    void insufficientFundsDoesNotChangeBalancesOrCreateLedgerRows() {
        assertThatThrownBy(() -> transfers.transfer(userId, "funds-" + UUID.randomUUID(),
                request(senderId, receiverId, "101.00", "INR"))).isInstanceOf(InsufficientBalanceException.class);

        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(balance(receiverId)).isEqualByComparingTo("40.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT financial_status FROM transactions WHERE sender_account_id = ? " +
                "ORDER BY transaction_id DESC LIMIT 1", String.class, senderId)).isEqualTo("FAILED");
    }

    @Test
    void zeroNegativeAndExcessPrecisionAmountsAreRejectedBeforePersistence() {
        for (String raw : new String[]{"0", "-1", "0.00001"}) {
            assertThatThrownBy(() -> transfers.transfer(userId, "invalid-" + UUID.randomUUID(),
                    request(senderId, receiverId, raw, "INR"))).isInstanceOf(InvalidAmountException.class);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE sender_account_id = ?",
                Integer.class, senderId)).isZero();
    }

    @Test
    void unsupportedCurrencyAndSelfTransferAreRejected() {
        assertThatThrownBy(() -> transfers.transfer(userId, "currency-" + UUID.randomUUID(),
                request(senderId, receiverId, "1", "USD"))).isInstanceOf(UnsupportedCurrencyException.class);
        assertThatThrownBy(() -> transfers.transfer(userId, "self-" + UUID.randomUUID(),
                request(senderId, senderId, "1", "INR"))).isInstanceOf(SelfTransferException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE sender_account_id = ?",
                Integer.class, senderId)).isZero();
    }

    @Test
    void inactiveAndMissingAccountsAreRejectedWithoutFinancialWrites() {
        jdbc.update("UPDATE accounts SET status='FROZEN' WHERE account_id = ?", senderId);
        assertThatThrownBy(() -> transfers.transfer(userId, "inactive-" + UUID.randomUUID(),
                request(senderId, receiverId, "1", "INR"))).isInstanceOf(AccountInactiveException.class);
        assertThatThrownBy(() -> transfers.transfer(userId, "missing-" + UUID.randomUUID(),
                request(999999999L, receiverId, "1", "INR"))).isInstanceOf(AccountNotFoundException.class);
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries", Integer.class)).isZero();
    }

    @Test
    void simulatedFailureAfterDebitRollsBackBalancesAndLedgerThenRecordsRollback() {
        String key = "rollback-" + UUID.randomUUID();
        doThrow(new IllegalStateException("simulated persistence fault")).when(faultProbe).afterSenderDebit();

        assertThatThrownBy(() -> transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR")))
                .isInstanceOf(TransactionFailedException.class);

        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(balance(receiverId)).isEqualByComparingTo("40.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT financial_status FROM transactions WHERE sender_account_id = ? " +
                "ORDER BY transaction_id DESC LIMIT 1", String.class, senderId)).isEqualTo("ROLLED_BACK");
        assertThat(jdbc.queryForObject("SELECT status FROM idempotency_keys WHERE idempotency_key = ?",
                String.class, key)).isEqualTo("REJECTED");
    }

    @Test
    void sameIdempotencyKeyReplaysAndDifferentPayloadConflicts() {
        String key = "replay-" + UUID.randomUUID();
        TransferRequest request = request(senderId, receiverId, "15", "INR");
        TransferResult initial = transfers.transfer(userId, key, request);
        TransferResult replay = transfers.transfer(userId, key, request);

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.transaction().transactionId()).isEqualTo(initial.transaction().transactionId());
        assertThatThrownBy(() -> transfers.transfer(userId, key, request(senderId, receiverId, "16", "INR")))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThat(balance(senderId)).isEqualByComparingTo("85.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE sender_account_id = ?",
                Integer.class, senderId)).isEqualTo(1);
    }

    @Test
    void transientRiskFailureSchedulesRecoveryAndCompletesOnceAfterRiskOnlyRetry() {
        String key = "risk-retry-" + UUID.randomUUID();
        when(riskClient.assess(any())).thenThrow(new RiskServiceUnavailableException())
                .thenReturn(lowRiskResponse());

        assertThatThrownBy(() -> transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR")))
                .isInstanceOf(RiskServiceUnavailableException.class);
        Long transactionId = jdbc.queryForObject("SELECT transaction_id FROM idempotency_keys WHERE idempotency_key=?",
                Long.class, key);
        assertThat(jdbc.queryForObject("SELECT risk_status FROM transactions WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("UNAVAILABLE");
        jdbc.update("UPDATE transactions SET risk_retry_after=UTC_TIMESTAMP(6) WHERE transaction_id=?", transactionId);
        transfers.retryDueRiskAssessments();
        TransferResult retry = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        assertThat(retry.transaction().financialStatus()).isEqualTo("SUCCESS");
        assertThat(balance(senderId)).isEqualByComparingTo("90.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE sender_account_id=?",
                Integer.class, senderId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, retry.transaction().transactionId())).isEqualTo(2);
    }

    @Test
    void retryWithNullDeviceHashCompletesWithoutNullPointerAndExecutesOnce() {
        String key = "risk-retry-null-device-" + UUID.randomUUID();
        TransferRequest noDevice = new TransferRequest(senderId, receiverId, new BigDecimal("10"), "INR", null);
        when(riskClient.assess(any())).thenThrow(new RiskServiceUnavailableException())
                .thenReturn(lowRiskResponse());

        assertThatThrownBy(() -> transfers.transfer(userId, key, noDevice))
                .isInstanceOf(RiskServiceUnavailableException.class);
        Long transactionId = jdbc.queryForObject("SELECT transaction_id FROM idempotency_keys WHERE idempotency_key=?",
                Long.class, key);
        assertThat(jdbc.queryForObject("SELECT device_hash FROM transactions WHERE transaction_id=?",
                String.class, transactionId)).isNull();
        jdbc.update("UPDATE transactions SET risk_retry_after=UTC_TIMESTAMP(6) WHERE transaction_id=?", transactionId);

        transfers.retryDueRiskAssessments();
        TransferResult completed = transfers.transfer(userId, key, noDevice);

        assertThat(completed.transaction().financialStatus()).isEqualTo("SUCCESS");
        assertThat(balance(senderId)).isEqualByComparingTo("90.0000");
        assertThat(balance(receiverId)).isEqualByComparingTo("50.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE transaction_id=? " +
                "AND event_type='TRANSFER_SUCCEEDED'", Integer.class, transactionId)).isEqualTo(1);
    }

    @Test
    void transientOutageUsesScheduledBackoffAndEventuallyFailsClosed() {
        when(riskClient.assess(any())).thenThrow(new RiskServiceUnavailableException());
        String key = "risk-exhausted-" + UUID.randomUUID();
        assertThatThrownBy(() -> transfers.transfer(userId, key,
                request(senderId, receiverId, "10", "INR")))
                .isInstanceOf(RiskServiceUnavailableException.class);
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        Long transactionId = jdbc.queryForObject("SELECT transaction_id FROM idempotency_keys WHERE idempotency_key=?",
                Long.class, key);
        for (int attempt = 2; attempt <= 3; attempt++) {
            jdbc.update("UPDATE transactions SET risk_retry_after=UTC_TIMESTAMP(6) WHERE transaction_id=?", transactionId);
            transfers.retryDueRiskAssessments();
        }
        assertThat(jdbc.queryForObject("SELECT risk_status FROM transactions WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("RETRY_EXHAUSTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM risk_assessment_attempts WHERE outcome='FAILURE' " +
                        "AND transaction_id=(SELECT transaction_id FROM idempotency_keys WHERE idempotency_key=?)",
                Integer.class, key)).isEqualTo(3);
    }

    @Test
    void concurrentRetryWorkersClaimOnceAndFinancialReplayExecutesOnlyOnce() throws Exception {
        String key = "risk-retry-concurrent-" + UUID.randomUUID();
        AtomicInteger assessments = new AtomicInteger();
        when(riskClient.assess(any())).thenAnswer(invocation -> {
            int call = assessments.incrementAndGet();
            if (call == 1) throw new RiskServiceUnavailableException();
            if (call == 2) {
                Thread.sleep(200);
                return lowRiskResponse();
            }
            throw new AssertionError("A duplicate retry reached the risk client");
        });
        assertThatThrownBy(() -> transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR")))
                .isInstanceOf(RiskServiceUnavailableException.class);
        Long transactionId = jdbc.queryForObject("SELECT transaction_id FROM idempotency_keys WHERE idempotency_key=?",
                Long.class, key);
        jdbc.update("UPDATE transactions SET risk_retry_after=UTC_TIMESTAMP(6) WHERE transaction_id=?", transactionId);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> { ready.countDown(); start.await(); transfers.retryDueRiskAssessments(); return null; });
            var second = workers.submit(() -> { ready.countDown(); start.await(); transfers.retryDueRiskAssessments(); return null; });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            workers.shutdownNow();
        }

        assertThat(assessments).hasValue(2);
        assertThat(jdbc.queryForObject("SELECT risk_attempts FROM transactions WHERE transaction_id=?",
                Integer.class, transactionId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM risk_assessment_attempts WHERE transaction_id=?",
                Integer.class, transactionId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT financial_status FROM transactions WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("PENDING");
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isZero();

        TransferResult completed = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        TransferResult replay = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        assertThat(completed.transaction().financialStatus()).isEqualTo("SUCCESS");
        assertThat(replay.transaction().transactionId()).isEqualTo(transactionId);
        assertThat(balance(senderId)).isEqualByComparingTo("90.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isEqualTo(2);
    }

    @Test
    void authorizedReviewApprovalUsesFinancialChecksAndPersistsHistory() throws Exception {
        when(riskClient.assess(any())).thenReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.95"), "HIGH", "REVIEW", "test-model-v1",
                java.util.List.of("test_signal"), "UNCALIBRATED_MODEL_SCORE"));
        String key = "review-api-" + UUID.randomUUID();
        TransferResult pending = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        mvc.perform(post("/api/risk/reviews/{id}/decision", pending.transaction().transactionId())
                        .with(MockOidcAuthentication.user(userId)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewer\":\"forged-reviewer\",\"decision\":\"APPROVED\",\"note\":\"checked\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/risk/reviews/{id}/decision", pending.transaction().transactionId())
                        .with(MockOidcAuthentication.operator(userId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/risk/reviews/{id}/decision", pending.transaction().transactionId())
                        .with(MockOidcAuthentication.operator(userId)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewer\":\"forged-reviewer\",\"decision\":\"APPROVED\",\"note\":\"checked\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.financialStatus").value("SUCCESS"));
        assertThat(balance(senderId)).isEqualByComparingTo("90.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM risk_review_history WHERE transaction_id=?",
                Integer.class, pending.transaction().transactionId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT reviewer FROM risk_review_history WHERE transaction_id=?",
                String.class, pending.transaction().transactionId())).isEqualTo(Long.toString(userId));
        assertThat(jdbc.queryForObject("SELECT actor_user_id FROM risk_review_history WHERE transaction_id=?",
                Long.class, pending.transaction().transactionId())).isEqualTo(userId);
        assertThat(jdbc.queryForObject("SELECT actor_user_id FROM audit_logs WHERE transaction_id=? " +
                        "AND event_type='RISK_REVIEW_APPROVED'", Long.class, pending.transaction().transactionId()))
                .isEqualTo(userId);
        mvc.perform(post("/api/risk/reviews/{id}/decision", pending.transaction().transactionId())
                        .with(MockOidcAuthentication.user(userId)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewer\":\"forged-reviewer\",\"decision\":\"APPROVED\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectionRecordsMappedOperatorAndAppearsInReviewHistory() throws Exception {
        when(riskClient.assess(any())).thenReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.95"), "HIGH", "REVIEW", "test-model-v1",
                java.util.List.of("test_signal"), "UNCALIBRATED_MODEL_SCORE"));
        TransferResult pending = transfers.transfer(userId, "review-reject-" + UUID.randomUUID(),
                request(senderId, receiverId, "10", "INR"));

        mvc.perform(post("/api/risk/reviews/{id}/decision", pending.transaction().transactionId())
                        .with(MockOidcAuthentication.operator(userId)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REJECTED\",\"note\":\"manual review\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.financialStatus").value("PENDING"))
                .andExpect(jsonPath("$.riskStatus").value("REVIEW_REJECTED"));
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT actor_user_id FROM audit_logs WHERE transaction_id=? " +
                "AND event_type='RISK_REVIEW_REJECTED'", Long.class, pending.transaction().transactionId()))
                .isEqualTo(userId);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/risk/reviews/{id}/history", pending.transaction().transactionId())
                        .with(MockOidcAuthentication.operator(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviews[0].decision").value("REJECTED"))
                .andExpect(jsonPath("$.reviews[0].actorUserId").value(userId));
    }

    @Test
    void sameKeyRecoversPersistedAssessmentBeforeTransferCommit() {
        when(riskClient.assess(any())).thenReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.95"), "HIGH", "REVIEW", "test-model-v1",
                java.util.List.of("test_signal"), "UNCALIBRATED_MODEL_SCORE"));
        String key = "assessment-recovery-" + UUID.randomUUID();
        // Seed a durable assessed/PENDING state as if the process stopped after scoring persistence.
        TransferResult pending = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        jdbc.update("UPDATE transactions SET risk_status='ASSESSED', risk_score=0.05, risk_level='LOW' " +
                "WHERE transaction_id=?", pending.transaction().transactionId());
        when(riskClient.assess(any())).thenThrow(new AssertionError("persisted assessment must be reused"));
        TransferResult recovered = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        assertThat(recovered.transaction().financialStatus()).isEqualTo("SUCCESS");
        assertThat(balance(senderId)).isEqualByComparingTo("90.0000");
        TransferResult replay = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        assertThat(replay.transaction().financialStatus()).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM risk_assessment_attempts WHERE transaction_id=?",
                Integer.class, replay.transaction().transactionId())).isEqualTo(1);
    }

    @Test
    void highRiskRequiresReviewWithoutMovingFunds() {
        when(riskClient.assess(any())).thenReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.95"), "HIGH", "REVIEW", "test-model-v1",
                java.util.List.of("test_signal"), "UNCALIBRATED_MODEL_SCORE"));
        TransferResult result = transfers.transfer(userId, "review-" + UUID.randomUUID(),
                request(senderId, receiverId, "10", "INR"));
        assertThat(result.transaction().financialStatus()).isEqualTo("PENDING");
        assertThat(result.transaction().riskStatus()).isEqualTo("PENDING_REVIEW");
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries", Integer.class)).isZero();
    }

    @Test
    void unavailableHttpResponseIdentifiesPendingScheduledRetry() throws Exception {
        when(riskClient.assess(any())).thenThrow(new RiskServiceUnavailableException());
        mvc.perform(post("/api/transactions/transfer")
                        .with(MockOidcAuthentication.user(userId)).with(csrf())
                        .header("Idempotency-Key", "http-risk-down-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(senderId, receiverId, "5", "INR"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.transactionId").isNumber())
                .andExpect(jsonPath("$.financialStatus").value("PENDING"))
                .andExpect(jsonPath("$.riskStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.retryable").value(true));
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
    }

    @Test
    void malformedRiskResponseFailsClosedAndFinancialFailureRetainsSuccessfulAssessment() {
        when(riskClient.assess(any())).thenReturn(new RiskScoreResponse("bad-schema", "ASSESSED",
                new BigDecimal("0.05"), "LOW", "PROCEED", "test-model-v1",
                java.util.List.of(), "UNCALIBRATED_MODEL_SCORE"));
        assertThatThrownBy(() -> transfers.transfer(userId, "bad-risk-" + UUID.randomUUID(),
                request(senderId, receiverId, "10", "INR"))).isInstanceOf(RiskServiceUnavailableException.class);
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(balance(receiverId)).isEqualByComparingTo("40.0000");
        Long malformedTransactionId = jdbc.queryForObject("SELECT transaction_id FROM transactions " +
                "WHERE sender_account_id=? ORDER BY transaction_id DESC LIMIT 1", Long.class, senderId);
        assertThat(jdbc.queryForObject("SELECT financial_status FROM transactions WHERE transaction_id=?",
                String.class, malformedTransactionId)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT risk_status FROM transactions WHERE transaction_id=?",
                String.class, malformedTransactionId)).isEqualTo("RETRY_EXHAUSTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, malformedTransactionId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM risk_assessment_attempts " +
                "WHERE transaction_id=? AND outcome='FAILURE'", Integer.class, malformedTransactionId)).isEqualTo(1);

        doReturn(lowRiskResponse()).when(riskClient).assess(any());
        doThrow(new IllegalStateException("simulated persistence fault")).when(faultProbe).afterSenderDebit();
        String key = "risk-then-rollback-" + UUID.randomUUID();
        assertThatThrownBy(() -> transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR")))
                .isInstanceOf(TransactionFailedException.class);
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT risk_status FROM transactions WHERE sender_account_id=? " +
                "ORDER BY transaction_id DESC LIMIT 1", String.class, senderId)).isEqualTo("ASSESSED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries", Integer.class)).isZero();
    }

    @Test
    void operatorDepositAndWithdrawalAreAtomicAndAudited() throws Exception {
        mvc.perform(post("/api/accounts/{id}/deposit", senderId)
                        .with(MockOidcAuthentication.operator(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":20,\"currency\":\"INR\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/accounts/{id}/withdraw", senderId)
                        .with(MockOidcAuthentication.operator(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":5,\"currency\":\"INR\"}"))
                .andExpect(status().isOk());
        assertThat(balance(senderId)).isEqualByComparingTo("115.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM balance_adjustments WHERE account_id = ?",
                Integer.class, senderId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM balance_adjustments WHERE account_id=? AND actor_user_id=?",
                Integer.class, senderId, userId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE actor_user_id=? " +
                        "AND JSON_UNQUOTE(JSON_EXTRACT(description,'$.accountId'))=?", Integer.class,
                userId, Long.toString(senderId))).isEqualTo(2);
        assertThat(reconciledBalance(senderId)).isEqualByComparingTo(balance(senderId));
        assertThatThrownBy(() -> adjustments.deposit(senderId, MockOidcAuthentication.principal(userId, false),
                new BalanceAdjustmentRequest(new BigDecimal("1"), "INR")))
                .isInstanceOf(OperatorAuthorizationException.class);
    }

    @Test
    void operatorWithdrawalCannotOverdraw() {
        assertThatThrownBy(() -> adjustments.withdraw(senderId, MockOidcAuthentication.principal(userId, true),
                new BalanceAdjustmentRequest(new BigDecimal("101"), "INR")))
                .isInstanceOf(InsufficientBalanceException.class);
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM balance_adjustments WHERE account_id = ?",
                Integer.class, senderId)).isZero();
    }

    @Test
    void transferEndpointReturnsSafeSuccessfulResource() throws Exception {
        mvc.perform(post("/api/transactions/transfer")
                        .with(MockOidcAuthentication.user(userId)).with(csrf())
                        .header("Idempotency-Key", "http-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(senderId, receiverId, "3.25", "INR"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.financialStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.riskStatus").value("ASSESSED"));
    }

    @Test
    void operatorRecoveryAssessesOnlyAndSameKeyReplayExecutesExactlyOnce() {
        String key = "operator-recovery-low-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        doReturn(lowRiskResponse()).when(riskClient).assess(any());
        var operator = MockOidcAuthentication.principal(userId, true);

        var recovered = transfers.recoverRiskAssessment(transactionId, operator, "Risk service restored");
        assertThat(recovered.riskStatus()).isEqualTo("ASSESSED");
        assertThat(recovered.financialStatus()).isEqualTo("PENDING");
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(balance(receiverId)).isEqualByComparingTo("40.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isZero();
        assertThat(jdbc.queryForObject("SELECT actor_user_id FROM risk_assessment_attempts WHERE transaction_id=? " +
                "AND attempt_type='OPERATOR_RECOVERY'", Long.class, transactionId)).isEqualTo(userId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE transaction_id=? " +
                "AND event_type='RISK_RECOVERY_SUCCEEDED' AND actor_user_id=? " +
                "AND JSON_UNQUOTE(JSON_EXTRACT(description,'$.note'))='Risk service restored'",
                Integer.class, transactionId, userId)).isEqualTo(1);

        var completed = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        var replayed = transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR"));
        assertThat(completed.transaction().transactionId()).isEqualTo(transactionId);
        assertThat(replayed.transaction().financialStatus()).isEqualTo("SUCCESS");
        assertThat(balance(senderId)).isEqualByComparingTo("90.0000");
        assertThat(balance(receiverId)).isEqualByComparingTo("50.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE transaction_id=? " +
                "AND event_type='TRANSFER_SUCCEEDED'", Integer.class, transactionId)).isEqualTo(1);
    }

    @Test
    void highRiskRecoveryRequiresSeparateHumanDecisionAndCanBeApprovedWithRequiredNote() {
        String key = "operator-recovery-high-approve-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        doReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.95"), "HIGH", "REVIEW", "test-model-v1", java.util.List.of("signal"),
                "UNCALIBRATED_MODEL_SCORE")).when(riskClient).assess(any());
        var recovered = transfers.recoverRiskAssessment(transactionId,
                MockOidcAuthentication.principal(userId, true), "Reassess before review");
        assertThat(recovered.riskStatus()).isEqualTo("PENDING_REVIEW");
        assertThat(recovered.financialStatus()).isEqualTo("PENDING");
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isZero();

        var approved = transfers.resolveReview(transactionId, MockOidcAuthentication.principal(userId, true),
                "APPROVED", "Reviewed supporting evidence");
        assertThat(approved.financialStatus()).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT decision FROM risk_review_history WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("SELECT note FROM risk_review_history WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("Reviewed supporting evidence");
        assertThat(jdbc.queryForObject("SELECT actor_user_id FROM risk_review_history WHERE transaction_id=?",
                Long.class, transactionId)).isEqualTo(userId);
    }

    @Test
    void highRiskRecoveryCanBeRejectedWithRequiredActorAndNote() {
        String key = "operator-recovery-high-reject-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        doReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.95"), "HIGH", "REVIEW", "test-model-v1", java.util.List.of("signal"),
                "UNCALIBRATED_MODEL_SCORE")).when(riskClient).assess(any());
        transfers.recoverRiskAssessment(transactionId, MockOidcAuthentication.principal(userId, true), "Repeat scoring");
        var rejected = transfers.resolveReview(transactionId, MockOidcAuthentication.principal(userId, true),
                "REJECTED", "High risk confirmed");
        assertThat(rejected.riskStatus()).isEqualTo("REVIEW_REJECTED");
        assertThat(rejected.financialStatus()).isEqualTo("PENDING");
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isZero();
    }

    @Test
    void recoveryFailureStaysExhaustedAndThreeAttemptsAreEnforced() {
        String key = "operator-recovery-limit-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        doThrow(new RiskServiceUnavailableException()).when(riskClient).assess(any());
        var operator = MockOidcAuthentication.principal(userId, true);
        for (int i = 1; i <= 3; i++) {
            assertThatThrownBy(() -> transfers.recoverRiskAssessment(transactionId, operator, "Retry assessment"))
                    .isInstanceOf(RiskServiceUnavailableException.class);
            assertThat(jdbc.queryForObject("SELECT risk_status FROM transactions WHERE transaction_id=?",
                    String.class, transactionId)).isEqualTo("RETRY_EXHAUSTED");
            assertThat(jdbc.queryForObject("SELECT financial_status FROM transactions WHERE transaction_id=?",
                    String.class, transactionId)).isEqualTo("PENDING");
        }
        int callsBeforeRejected = org.mockito.Mockito.mockingDetails(riskClient).getInvocations().size();
        assertThatThrownBy(() -> transfers.recoverRiskAssessment(transactionId, operator, "Over limit attempt"))
                .isInstanceOf(com.txnflow.exception.ConcurrencyConflictException.class);
        assertThat(org.mockito.Mockito.mockingDetails(riskClient).getInvocations().size()).isEqualTo(callsBeforeRejected);
        assertThat(jdbc.queryForObject("SELECT risk_recovery_attempts FROM transactions WHERE transaction_id=?",
                Integer.class, transactionId)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM risk_assessment_attempts WHERE transaction_id=? " +
                "AND attempt_type='OPERATOR_RECOVERY' AND outcome='FAILURE'", Integer.class, transactionId)).isEqualTo(3);
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isZero();
    }

    @Test
    void malformedRecoveryResponseFailsClosedWithoutFinancialWrites() {
        String key = "operator-recovery-malformed-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        doReturn(new RiskScoreResponse("bad-schema", "ASSESSED",
                new BigDecimal("0.01"), "LOW", "PROCEED", "test-model-v1", java.util.List.of(),
                "UNCALIBRATED_MODEL_SCORE")).when(riskClient).assess(any());
        assertThatThrownBy(() -> transfers.recoverRiskAssessment(transactionId,
                MockOidcAuthentication.principal(userId, true), "Reject malformed payload"))
                .isInstanceOf(RiskServiceUnavailableException.class);
        assertThat(jdbc.queryForObject("SELECT risk_status FROM transactions WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("RETRY_EXHAUSTED");
        assertThat(jdbc.queryForObject("SELECT risk_score FROM transactions WHERE transaction_id=?",
                BigDecimal.class, transactionId)).isNull();
        assertThat(jdbc.queryForObject("SELECT financial_status FROM transactions WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE transaction_id=?",
                Integer.class, transactionId)).isZero();
        assertThat(balance(senderId)).isEqualByComparingTo("100.0000");
        assertThat(jdbc.queryForObject("SELECT outcome FROM risk_assessment_attempts WHERE transaction_id=? " +
                "AND attempt_type='OPERATOR_RECOVERY'", String.class, transactionId)).isEqualTo("FAILURE");
    }

    @Test
    void concurrentRecoveryRequestsHaveOneClaimAndOneRiskCall() throws Exception {
        String key = "operator-recovery-concurrent-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        CountDownLatch enteredRisk = new CountDownLatch(1);
        CountDownLatch finishRisk = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        org.mockito.Mockito.doAnswer(invocation -> {
            calls.incrementAndGet(); enteredRisk.countDown();
            if (!finishRisk.await(10, TimeUnit.SECONDS)) throw new AssertionError("risk call was not released");
            return lowRiskResponse();
        }).when(riskClient).assess(any());
        var operator = MockOidcAuthentication.principal(userId, true);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> first = pool.submit(() -> transfers.recoverRiskAssessment(transactionId, operator, "Operator retry"));
            assertThat(enteredRisk.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> transfers.recoverRiskAssessment(transactionId, operator, "Concurrent retry"))
                    .isInstanceOf(com.txnflow.exception.ConcurrencyConflictException.class);
            finishRisk.countDown();
            first.get(10, TimeUnit.SECONDS);
        } finally {
            finishRisk.countDown();
            pool.shutdownNow();
        }
        assertThat(calls).hasValue(1);
        assertThat(jdbc.queryForObject("SELECT risk_recovery_attempts FROM transactions WHERE transaction_id=?",
                Integer.class, transactionId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM risk_assessment_attempts WHERE transaction_id=? " +
                "AND attempt_type='OPERATOR_RECOVERY'", Integer.class, transactionId)).isEqualTo(1);
    }

    @Test
    void staleRecoveryClaimCannotOverwriteNewerClaimResult() throws Exception {
        String key = "operator-recovery-stale-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        org.mockito.Mockito.doAnswer(invocation -> {
            if (calls.incrementAndGet() == 1) {
                firstEntered.countDown();
                if (!releaseFirst.await(10, TimeUnit.SECONDS)) throw new AssertionError("stale call was not released");
                return new RiskScoreResponse("txnflow.risk.v1", "ASSESSED", new BigDecimal("0.95"),
                        "HIGH", "REVIEW", "stale-model", java.util.List.of(), "UNCALIBRATED_MODEL_SCORE");
            }
            return lowRiskResponse();
        }).when(riskClient).assess(any());
        var operator = MockOidcAuthentication.principal(userId, true);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> oldClaim = pool.submit(() -> transfers.recoverRiskAssessment(transactionId, operator, "First claim"));
            assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();
            jdbc.update("UPDATE transactions SET updated_at=TIMESTAMPADD(SECOND,-60,UTC_TIMESTAMP(6)) " +
                    "WHERE transaction_id=?", transactionId);
        var queueItem = riskReviews.retryQueue(200, 30).stream()
                .filter(item -> ((Number) item.get("transactionId")).longValue() == transactionId)
                .findFirst().orElseThrow();
        assertThat(queueItem.get("riskStatus")).isEqualTo("ASSESSING");
        assertThat(queueItem.get("recoveryAvailable")).isEqualTo(true);
        assertThat(queueItem.get("recoveriesRemaining")).isEqualTo(2);
            var current = transfers.recoverRiskAssessment(transactionId, operator, "Replacement claim");
            assertThat(current.riskStatus()).isEqualTo("ASSESSED");
            releaseFirst.countDown();
            oldClaim.get(10, TimeUnit.SECONDS);
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
        assertThat(calls).hasValue(2);
        assertThat(jdbc.queryForObject("SELECT risk_status FROM transactions WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("ASSESSED");
        assertThat(jdbc.queryForObject("SELECT risk_score FROM transactions WHERE transaction_id=?",
                BigDecimal.class, transactionId)).isEqualByComparingTo("0.05");
        assertThat(jdbc.queryForObject("SELECT risk_recovery_attempts FROM transactions WHERE transaction_id=?",
                Integer.class, transactionId)).isEqualTo(2);
    }

    @Test
    void operatorRecoveryEndpointRequiresOperatorAndMandatoryNote() throws Exception {
        String key = "operator-recovery-auth-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        mvc.perform(post("/api/risk/reviews/{id}/recover", transactionId)
                        .with(MockOidcAuthentication.user(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"not allowed\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/risk/reviews/{id}/recover", transactionId)
                        .with(MockOidcAuthentication.operator(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"   \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/risk/reviews/{id}/decision", transactionId)
                        .with(MockOidcAuthentication.operator(userId)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"REJECTED\",\"note\":\" \"}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT risk_recovery_attempts FROM transactions WHERE transaction_id=?",
                Integer.class, transactionId)).isZero();
    }

    @Test
    void recoveryHistoryEndpointIncludesAttemptKindActorOutcomeAndTimestamp() throws Exception {
        String key = "operator-recovery-history-" + UUID.randomUUID();
        long transactionId = exhaustTransaction(key);
        doReturn(lowRiskResponse()).when(riskClient).assess(any());
        transfers.recoverRiskAssessment(transactionId, MockOidcAuthentication.principal(userId, true), "History note");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/risk/reviews/{id}/history", transactionId)
                        .with(MockOidcAuthentication.operator(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attempts.length()").value(4))
                .andExpect(jsonPath("$.attempts[3].attemptType").value("OPERATOR_RECOVERY"))
                .andExpect(jsonPath("$.attempts[3].actorUserId").value((int) userId))
                .andExpect(jsonPath("$.attempts[3].outcome").value("SUCCESS"))
                .andExpect(jsonPath("$.attempts[3].createdAt").isNotEmpty());
    }

    private long exhaustTransaction(String key) {
        when(riskClient.assess(any())).thenThrow(new RiskServiceUnavailableException());
        assertThatThrownBy(() -> transfers.transfer(userId, key, request(senderId, receiverId, "10", "INR")))
                .isInstanceOf(RiskServiceUnavailableException.class);
        Long transactionId = jdbc.queryForObject("SELECT transaction_id FROM idempotency_keys WHERE idempotency_key=?",
                Long.class, key);
        for (int attempt = 2; attempt <= 3; attempt++) {
            jdbc.update("UPDATE transactions SET risk_retry_after=UTC_TIMESTAMP(6) WHERE transaction_id=?", transactionId);
            transfers.retryDueRiskAssessments();
        }
        assertThat(jdbc.queryForObject("SELECT risk_status FROM transactions WHERE transaction_id=?",
                String.class, transactionId)).isEqualTo("RETRY_EXHAUSTED");
        return transactionId;
    }

    private RiskScoreResponse lowRiskResponse() {
        return new RiskScoreResponse("txnflow.risk.v1", "ASSESSED", new BigDecimal("0.05"),
                "LOW", "PROCEED", "test-model-v1", java.util.List.of("test_signal"),
                "UNCALIBRATED_MODEL_SCORE");
    }

    private long insertAccount(String openingBalance, String status) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(
                    "INSERT INTO accounts (user_id, balance, currency, status) VALUES (?, ?, 'INR', ?)",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            statement.setBigDecimal(2, new BigDecimal(openingBalance));
            statement.setString(3, status);
            return statement;
        }, key);
        long accountId = key.getKey().longValue();
        jdbc.update("INSERT INTO account_opening_balances (account_id, opening_balance, currency, source) " +
                "VALUES (?, ?, 'INR', 'SEED_IMPORT')", accountId, new BigDecimal(openingBalance));
        return accountId;
    }

    private TransferRequest request(long sender, long receiver, String amount, String currency) {
        return new TransferRequest(sender, receiver, new BigDecimal(amount), currency);
    }

    private BigDecimal balance(long accountId) {
        return jdbc.queryForObject("SELECT balance FROM accounts WHERE account_id = ?", BigDecimal.class, accountId);
    }

    private BigDecimal reconciledBalance(long accountId) {
        return jdbc.queryForObject("SELECT ob.opening_balance " +
                "+ COALESCE((SELECT SUM(CASE le.entry_type WHEN 'CREDIT' THEN le.amount ELSE -le.amount END) " +
                "FROM ledger_entries le WHERE le.account_id = ob.account_id), 0) " +
                "+ COALESCE((SELECT SUM(CASE ba.adjustment_type WHEN 'DEPOSIT' THEN ba.amount ELSE -ba.amount END) " +
                "FROM balance_adjustments ba WHERE ba.account_id = ob.account_id), 0) " +
                "FROM account_opening_balances ob WHERE ob.account_id = ?", BigDecimal.class, accountId);
    }
}
