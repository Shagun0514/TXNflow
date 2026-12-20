package com.txnflow;

import com.txnflow.dto.TransferRequest;
import com.txnflow.dto.BalanceAdjustmentRequest;
import com.txnflow.exception.IdempotencyConflictException;
import com.txnflow.model.TransferResult;
import com.txnflow.service.TransferFaultProbe;
import com.txnflow.service.TransferService;
import com.txnflow.service.BalanceAdjustmentService;
import com.txnflow.risk.RiskScoringClient;
import com.txnflow.risk.RiskScoreResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

/** Calls the production transfer service against MySQL; no in-memory database or repository mocks. */
@SpringBootTest
class ConcurrencyIntegrationTest {
    private static final int WORKERS = 16;
    private static final List<Long> USERS = new ArrayList<>();
    private static final List<Long> ACCOUNTS = new ArrayList<>();
    private static final List<String> REPORT_LINES = new ArrayList<>();

    @Autowired JdbcTemplate jdbc;
    @Autowired TransferService transfers;
    @Autowired BalanceAdjustmentService adjustments;
    @MockitoBean TransferFaultProbe faultProbe;
    @MockitoBean RiskScoringClient riskClient;

    @BeforeEach
    void useDeterministicLowRiskAssessment() {
        when(riskClient.assess(any())).thenReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.05"), "LOW", "PROCEED", "test-model-v1",
                List.of("test_signal"), "UNCALIBRATED_MODEL_SCORE"));
    }

    @Test
    void mysqlConcurrencyScenariosPreserveFinancialInvariants() throws Exception {
        for (int size : configuredSizes()) {
            for (int repetition = 1; repetition <= configuredRepetitions(); repetition++) {
                if (enabled("same-sender")) sameSender(size, repetition);
                if (enabled("collectively-exceed")) collectivelyExceedBalance(size, repetition);
                if (enabled("opposite-directions")) oppositeDirections(size, repetition);
                if (enabled("same-key-same-payload")) sameKeySamePayload(size, repetition);
                if (enabled("same-key-different-payload")) sameKeyDifferentPayload(size, repetition);
                if (enabled("injected-rollback")) rollbackAlongsideTransfers(size, repetition);
                if (enabled("mixed-adjustments")) mixedAdjustments(size, repetition);
            }
        }
        assertThat(REPORT_LINES).isNotEmpty();
    }

    private void sameSender(int size, int repetition) throws Exception {
        Fixture f = fixture("same-sender", "10000", "0");
        Run run = execute(size, i -> transfer(f.user, "ss-" + UUID.randomUUID(), req(f, "1"), false));
        Snapshot s = verify(f);
        assertThat(s.success).isEqualTo(size);
        report("same-sender-r" + repetition, size, run, s, f);
    }

    private void collectivelyExceedBalance(int size, int repetition) throws Exception {
        Fixture f = fixture("competing", "100", "0");
        Run run = execute(size, i -> transfer(f.user, "over-" + UUID.randomUUID(), req(f, "20"), false));
        Snapshot s = verify(f);
        assertThat(s.success).isEqualTo(5);
        assertThat(s.failed).isEqualTo(size - 5);
        report("collectively-exceed-r" + repetition, size, run, s, f);
    }

    private void oppositeDirections(int size, int repetition) throws Exception {
        Fixture f = fixture("opposite", "100", "100");
        Run run = execute(size, i -> transfer(f.user, "opp-" + UUID.randomUUID(),
                i % 2 == 0 ? req(f.sender, f.receiver, "1") : req(f.receiver, f.sender, "1"), false));
        Snapshot s = verify(f);
        report("opposite-directions-r" + repetition, size, run, s, f);
        assertThat(s.success).isEqualTo(size);
    }

    private void sameKeySamePayload(int size, int repetition) throws Exception {
        Fixture f = fixture("same-key", "100", "0");
        String key = "same-key-" + UUID.randomUUID();
        Run run = execute(size, i -> transfer(f.user, key, req(f, "1"), false));
        Snapshot s = verify(f);
        assertThat(s.success).isEqualTo(1);
        assertThat(s.transactions).isEqualTo(1);
        assertThat(run.outcomes.stream().filter(o -> o.value != null && o.value.replayed()).count()).isEqualTo(size - 1L);
        report("same-key-same-payload-r" + repetition, size, run, s, f);
    }

    private void sameKeyDifferentPayload(int size, int repetition) throws Exception {
        Fixture f = fixture("key-conflict", "100", "0");
        String key = "conflict-key-" + UUID.randomUUID();
        Run run = execute(size, i -> transfer(f.user, key, req(f, i % 2 == 0 ? "1" : "2"), false));
        Snapshot s = verify(f);
        assertThat(s.transactions).isEqualTo(1);
        assertThat(run.outcomes.stream().filter(o -> o.error instanceof IdempotencyConflictException).count()).isGreaterThan(0);
        report("same-key-different-payload-r" + repetition, size, run, s, f);
    }

    private void rollbackAlongsideTransfers(int size, int repetition) throws Exception {
        Fixture f = fixture("rollback-mixed", "10000", "0");
        doAnswer(invocation -> {
            if (Thread.currentThread().getName().equals("txnflow-injected-failure"))
                throw new IllegalStateException("concurrency test injected failure");
            return null;
        }).when(faultProbe).afterSenderDebit();
        Run run = execute(size, i -> transfer(f.user, "mixed-" + UUID.randomUUID(), req(f, "1"), i == 0));
        Snapshot s = verify(f);
        assertThat(s.rolledBack).isEqualTo(1);
        assertThat(s.success).isEqualTo(size - 1);
        report("injected-rollback-r" + repetition, size, run, s, f);
    }

    private void mixedAdjustments(int size, int repetition) throws Exception {
        Fixture f = fixture("mixed-adjustments", "10000", "0");
        var operator = MockOidcAuthentication.principal(f.user, true);
        adjustments.deposit(f.sender, operator, new BalanceAdjustmentRequest(new BigDecimal("25"), "INR"));
        adjustments.withdraw(f.sender, operator, new BalanceAdjustmentRequest(new BigDecimal("10"), "INR"));
        Run run = execute(size, i -> transfer(f.user, "adjusted-" + UUID.randomUUID(), req(f, "1"), false));
        Snapshot s = verify(f, new BigDecimal("25"), new BigDecimal("10"));
        assertThat(s.success).isEqualTo(size);
        report("mixed-adjustments-r" + repetition, size, run, s, f);
    }

    private Run execute(int count, TaskFactory factory) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(WORKERS, count));
        int readyWorkers = Math.min(WORKERS, count);
        CountDownLatch ready = new CountDownLatch(readyWorkers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        long startNanos = System.nanoTime();
        try {
            for (int i = 0; i < count; i++) {
                int index = i;
                Callable<Outcome> call = factory.create(index);
                futures.add(pool.submit(() -> {
                    if (index < readyWorkers) ready.countDown();
                    if (!start.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("start gate timed out");
                    String old = Thread.currentThread().getName();
                    if (index == 0 && call instanceof InjectedFailureCall) Thread.currentThread().setName("txnflow-injected-failure");
                    try { return call.call(); }
                    finally { Thread.currentThread().setName(old); }
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> f : futures) outcomes.add(f.get(2, TimeUnit.MINUTES));
            return new Run(outcomes, Duration.ofNanos(System.nanoTime() - startNanos).toMillis());
        } finally {
            start.countDown();
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private Callable<Outcome> transfer(long ownerUserId, String key, TransferRequest request, boolean injectFailure) {
        if (injectFailure) return new InjectedFailureCall(ownerUserId, key, request);
        return () -> {
            try { return new Outcome(transfers.transfer(ownerUserId, key, request), null); }
            catch (RuntimeException ex) { return new Outcome(null, ex); }
        };
    }

    private final class InjectedFailureCall implements Callable<Outcome> {
        private final String key;
        private final TransferRequest request;
        private final long ownerUserId;
        private InjectedFailureCall(long ownerUserId, String key, TransferRequest request) {
            this.ownerUserId = ownerUserId; this.key = key; this.request = request;
        }
        @Override public Outcome call() {
            try { return new Outcome(transfers.transfer(ownerUserId, key, request), null); }
            catch (RuntimeException ex) { return new Outcome(null, ex); }
        }
    }

    private long ownerOf(long accountId) {
        return jdbc.queryForObject("SELECT user_id FROM accounts WHERE account_id=?", Long.class, accountId);
    }

    private Fixture fixture(String label, String firstBalance, String secondBalance) {
        String email = "phase4-" + label + "-" + UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO users(name,email) VALUES (?,?)", "Phase 4 " + label, email);
        long user = jdbc.queryForObject("SELECT user_id FROM users WHERE email=?", Long.class, email);
        USERS.add(user);
        long first = createAccount(user, firstBalance);
        long second = createAccount(user, secondBalance);
        return new Fixture(user, first, second, new BigDecimal(firstBalance), new BigDecimal(secondBalance),
                new BigDecimal(firstBalance).add(new BigDecimal(secondBalance)));
    }

    private long createAccount(long user, String balance) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var ps = connection.prepareStatement("INSERT INTO accounts(user_id,balance,currency,status) VALUES (?,?,'INR','ACTIVE')",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, user);
            ps.setBigDecimal(2, new BigDecimal(balance));
            return ps;
        }, key);
        long id = key.getKey().longValue();
        ACCOUNTS.add(id);
        jdbc.update("INSERT INTO account_opening_balances(account_id,opening_balance,currency,source) VALUES (?,?,'INR','ACCOUNT_CREATED')",
                id, new BigDecimal(balance));
        return id;
    }

    private Snapshot verify(Fixture f) { return verify(f, BigDecimal.ZERO, BigDecimal.ZERO); }
    private Snapshot verify(Fixture f, BigDecimal deposits, BigDecimal withdrawals) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE account_id IN (?,?) AND balance < 0",
                Integer.class, f.sender, f.receiver)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accounts a JOIN account_opening_balances ob USING(account_id) " +
                "WHERE a.account_id IN (?,?) AND a.balance <> ob.opening_balance " +
                "+ COALESCE((SELECT SUM(CASE le.entry_type WHEN 'CREDIT' THEN le.amount ELSE -le.amount END) FROM ledger_entries le WHERE le.account_id=a.account_id),0) " +
                "+ COALESCE((SELECT SUM(CASE ba.adjustment_type WHEN 'DEPOSIT' THEN ba.amount ELSE -ba.amount END) FROM balance_adjustments ba WHERE ba.account_id=a.account_id),0)",
                Integer.class, f.sender, f.receiver)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions t WHERE (t.sender_account_id IN (?,?) OR t.receiver_account_id IN (?,?)) " +
                "AND t.financial_status='SUCCESS' AND ((SELECT COUNT(*) FROM ledger_entries le WHERE le.transaction_id=t.transaction_id) <> 2 OR " +
                "(SELECT COUNT(*) FROM ledger_entries le WHERE le.transaction_id=t.transaction_id AND le.entry_type='DEBIT') <> 1 OR " +
                "(SELECT COUNT(*) FROM ledger_entries le WHERE le.transaction_id=t.transaction_id AND le.entry_type='CREDIT') <> 1 OR " +
                "(SELECT COALESCE(SUM(amount),0) FROM ledger_entries WHERE transaction_id=t.transaction_id AND entry_type='DEBIT') <> t.amount OR " +
                "(SELECT COALESCE(SUM(amount),0) FROM ledger_entries WHERE transaction_id=t.transaction_id AND entry_type='CREDIT') <> t.amount)",
                Integer.class, f.sender, f.receiver, f.sender, f.receiver)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions t WHERE (t.sender_account_id IN (?,?) OR t.receiver_account_id IN (?,?)) " +
                "AND t.financial_status <> 'SUCCESS' AND EXISTS (SELECT 1 FROM ledger_entries le WHERE le.transaction_id=t.transaction_id)",
                Integer.class, f.sender, f.receiver, f.sender, f.receiver)).isZero();
        BigDecimal actualTotal = jdbc.queryForObject("SELECT SUM(balance) FROM accounts WHERE account_id IN (?,?)", BigDecimal.class, f.sender, f.receiver);
        assertThat(actualTotal).isEqualByComparingTo(f.initialTotal.add(deposits).subtract(withdrawals));
        return jdbc.queryForObject("SELECT " +
                "(SELECT COUNT(*) FROM transactions WHERE sender_account_id IN (?,?) OR receiver_account_id IN (?,?)) tx_count," +
                "(SELECT COUNT(*) FROM transactions WHERE (sender_account_id IN (?,?) OR receiver_account_id IN (?,?)) AND financial_status='SUCCESS') succeeded," +
                "(SELECT COUNT(*) FROM transactions WHERE (sender_account_id IN (?,?) OR receiver_account_id IN (?,?)) AND financial_status='FAILED') failed," +
                "(SELECT COUNT(*) FROM transactions WHERE (sender_account_id IN (?,?) OR receiver_account_id IN (?,?)) AND financial_status='ROLLED_BACK') rolled_back," +
                "(SELECT COUNT(*) FROM idempotency_keys WHERE transaction_id IN (SELECT transaction_id FROM transactions WHERE sender_account_id IN (?,?) OR receiver_account_id IN (?,?))) key_count",
                (rs, row) -> new Snapshot(rs.getInt("tx_count"), rs.getInt("succeeded"), rs.getInt("failed"), rs.getInt("rolled_back"), rs.getInt("key_count")),
                f.sender, f.receiver, f.sender, f.receiver,
                f.sender, f.receiver, f.sender, f.receiver,
                f.sender, f.receiver, f.sender, f.receiver,
                f.sender, f.receiver, f.sender, f.receiver,
                f.sender, f.receiver, f.sender, f.receiver);
    }

    private void report(String scenario, int size, Run run, Snapshot s, Fixture f) {
        long conflicts = run.outcomes.stream().filter(o -> o.error instanceof IdempotencyConflictException).count();
        long replays = run.outcomes.stream().filter(o -> o.value != null && o.value.replayed()).count();
        long exceptionResponses = run.outcomes.stream().filter(o -> o.error != null).count();
        long lockErrors = run.outcomes.stream().filter(o -> hasSqlError(o.error, 1213, 1205)).count();
        String errorTypes = run.outcomes.stream().filter(o -> o.error != null)
                .map(o -> root(o.error).getClass().getSimpleName()).distinct().collect(java.util.stream.Collectors.joining(","));
        double throughput = run.elapsedMillis == 0 ? 0 : size * 1000.0 / run.elapsedMillis;
        BigDecimal finalSender = balance(f.sender);
        BigDecimal finalReceiver = balance(f.receiver);
        REPORT_LINES.add(String.format(java.util.Locale.ROOT,
                "| %s | %s | %s | %s | %s | %s | %d | %d | %d | %d | %d | %d | %d ms | %.2f req/s | %d | %d | %d | %d | %d | %s |",
                scenario, decimal(f.openingSender), decimal(f.openingReceiver), decimal(f.initialTotal),
                decimal(finalSender), decimal(finalReceiver),
                size, run.outcomes.size(), s.success, s.failed, s.rolledBack,
                conflicts, run.elapsedMillis, throughput, s.transactions, replays, exceptionResponses, lockErrors, 0,
                errorTypes.isEmpty() ? "—" : errorTypes));
        assertThat(run.outcomes).hasSize(size);
        assertThat(s.transactions).isEqualTo(s.success + s.failed + s.rolledBack);
        assertThat(s.transactions).isEqualTo(s.idempotencyClaims);
    }

    private static boolean hasSqlError(Throwable error, int... codes) {
        for (Throwable t = error; t != null; t = t.getCause()) if (t instanceof SQLException sql)
            for (int code : codes) if (sql.getErrorCode() == code) return true;
        return false;
    }
    private static Throwable root(Throwable error) {
        Throwable current = error;
        while (current != null && current.getCause() != null) current = current.getCause();
        return current == null ? error : current;
    }
    private static boolean enabled(String scenario) {
        String configured = System.getProperty("txnflow.stress.scenarios", "all");
        return configured.equalsIgnoreCase("all") || java.util.Arrays.stream(configured.split(","))
                .map(String::trim).anyMatch(scenario::equalsIgnoreCase);
    }

    private TransferRequest req(Fixture f, String amount) { return req(f.sender, f.receiver, amount); }
    private BigDecimal balance(long accountId) {
        return jdbc.queryForObject("SELECT balance FROM accounts WHERE account_id=?", BigDecimal.class, accountId);
    }
    private static String decimal(BigDecimal value) { return value.setScale(4).toPlainString(); }
    private TransferRequest req(long from, long to, String amount) { return new TransferRequest(from, to, new BigDecimal(amount), "INR"); }
    private static int[] configuredSizes() {
        return java.util.Arrays.stream(System.getProperty("txnflow.stress.sizes", "10,100").split(","))
                .map(String::trim).mapToInt(Integer::parseInt).toArray();
    }
    private static int configuredRepetitions() {
        return Integer.parseInt(System.getProperty("txnflow.stress.repetitions", "2"));
    }

    @AfterEach
    void cleanupGeneratedRows() {
        if (ACCOUNTS.isEmpty()) return;
        String marks = String.join(",", java.util.Collections.nCopies(ACCOUNTS.size(), "?"));
        String txSelect = "SELECT transaction_id FROM transactions WHERE sender_account_id IN (" + marks + ") OR receiver_account_id IN (" + marks + ")";
        List<Object> idsTwice = new ArrayList<>(ACCOUNTS);
        idsTwice.addAll(ACCOUNTS);
        jdbc.update("DELETE FROM audit_logs WHERE transaction_id IN (" + txSelect + ")", idsTwice.toArray());
        String accountIdsAsText = String.join(",", java.util.Collections.nCopies(ACCOUNTS.size(), "?"));
        Object[] accountIdsAsStrings = ACCOUNTS.stream().map(String::valueOf).toArray();
        jdbc.update("DELETE FROM audit_logs WHERE JSON_UNQUOTE(JSON_EXTRACT(description,'$.accountId')) IN (" + accountIdsAsText + ")",
                accountIdsAsStrings);
        jdbc.update("DELETE FROM ledger_entries WHERE transaction_id IN (" + txSelect + ")", idsTwice.toArray());
        jdbc.update("DELETE FROM risk_review_history WHERE transaction_id IN (" + txSelect + ")", idsTwice.toArray());
        jdbc.update("DELETE FROM risk_assessment_attempts WHERE transaction_id IN (" + txSelect + ")", idsTwice.toArray());
        jdbc.update("DELETE FROM idempotency_keys WHERE transaction_id IN (" + txSelect + ")", idsTwice.toArray());
        jdbc.update("DELETE FROM transactions WHERE sender_account_id IN (" + marks + ") OR receiver_account_id IN (" + marks + ")", idsTwice.toArray());
        jdbc.update("DELETE FROM balance_adjustments WHERE account_id IN (" + marks + ")", ACCOUNTS.toArray());
        jdbc.update("DELETE FROM account_opening_balances WHERE account_id IN (" + marks + ")", ACCOUNTS.toArray());
        jdbc.update("DELETE FROM accounts WHERE account_id IN (" + marks + ")", ACCOUNTS.toArray());
        jdbc.update("DELETE FROM users WHERE user_id IN (" + String.join(",", java.util.Collections.nCopies(USERS.size(), "?")) + ")", USERS.toArray());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE account_id IN (" + marks + ")", Integer.class, ACCOUNTS.toArray())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE user_id IN (" + String.join(",", java.util.Collections.nCopies(USERS.size(), "?")) + ")", Integer.class, USERS.toArray())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE JSON_UNQUOTE(JSON_EXTRACT(description,'$.accountId')) IN (" + accountIdsAsText + ")",
                Integer.class, accountIdsAsStrings)).isZero();
        assertSeedBaseline("alice@example.test", "10000.0000");
        assertSeedBaseline("bob@example.test", "2500.0000");
        ACCOUNTS.clear();
        USERS.clear();
    }

    private void assertSeedBaseline(String email, String expected) {
        BigDecimal[] amounts = jdbc.queryForObject("SELECT a.balance, ob.opening_balance FROM users u " +
                        "JOIN accounts a USING(user_id) JOIN account_opening_balances ob USING(account_id) " +
                        "WHERE u.email=? AND a.currency='INR'", (rs, row) -> new BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2)}, email);
        assertThat(amounts[0]).isEqualByComparingTo(expected);
        assertThat(amounts[1]).isEqualByComparingTo(expected);
    }

    @AfterAll
    static void writeResultArtifact() throws Exception {
        Path path = Path.of("target", "phase4-concurrency-results.md");
        Files.createDirectories(path.getParent());
        Files.writeString(path, "# Phase 4 concurrency run\n\n" +
                "Actual MySQL integration measurements. `Exception responses` counts returned exception outcomes; many are expected insufficient-balance failures or injected rollback. Lock errors count MySQL 1213/1205 in exception causes. Retry attempts are zero because this engine does not retry deadlocks.\n\n" +
                "Amounts are INR. Opening columns record isolated account baselines; final columns show balances before cleanup.\n\n" +
                "| Scenario | Opening sender | Opening receiver | Opening total | Final sender | Final receiver | Requests | Attempted | Successful | Failed | Rolled back | Idempotency conflicts | Elapsed | Throughput | Unique transactions | Replays | Exception responses | Deadlocks/timeouts | Retry attempts | Root error types |\n" +
                "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|\n" + String.join("\n", REPORT_LINES) + "\n");
    }

    private record Fixture(long user, long sender, long receiver, BigDecimal openingSender,
                           BigDecimal openingReceiver, BigDecimal initialTotal) {}
    private record Outcome(TransferResult value, RuntimeException error) {}
    private record Run(List<Outcome> outcomes, long elapsedMillis) {}
    private record Snapshot(int transactions, int success, int failed, int rolledBack, int idempotencyClaims) {}
    @FunctionalInterface private interface TaskFactory { Callable<Outcome> create(int index); }
}
