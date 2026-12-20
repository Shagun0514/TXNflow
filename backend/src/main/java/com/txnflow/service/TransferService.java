package com.txnflow.service;

import com.txnflow.dto.TransferRequest;
import com.txnflow.exception.AccountInactiveException;
import com.txnflow.exception.AccountNotFoundException;
import com.txnflow.exception.ConcurrencyConflictException;
import com.txnflow.exception.IdempotencyConflictException;
import com.txnflow.exception.InsufficientBalanceException;
import com.txnflow.exception.InvalidAmountException;
import com.txnflow.exception.InvalidIdempotencyKeyException;
import com.txnflow.exception.ResourceNotFoundException;
import com.txnflow.exception.SelfTransferException;
import com.txnflow.exception.TransactionFailedException;
import com.txnflow.exception.TxnFlowException;
import com.txnflow.exception.UnsupportedCurrencyException;
import com.txnflow.model.Account;
import com.txnflow.model.FinancialTransaction;
import com.txnflow.model.IdempotencyRecord;
import com.txnflow.model.TransferResult;
import com.txnflow.model.TxnFlowOidcUser;
import com.txnflow.repository.AccountRepository;
import com.txnflow.repository.AuditRepository;
import com.txnflow.repository.FinancialTransactionRepository;
import com.txnflow.repository.IdempotencyRepository;
import com.txnflow.repository.LedgerRepository;
import com.txnflow.repository.RiskReviewRepository;
import com.txnflow.service.OperatorAuthorizationService;
import com.txnflow.risk.RiskFeatureService;
import com.txnflow.risk.RiskScoreRequest;
import com.txnflow.risk.RiskScoreResponse;
import com.txnflow.risk.RiskScoringClient;
import com.txnflow.risk.RiskServiceUnavailableException;
import com.txnflow.risk.InvalidRiskResponseException;
import com.txnflow.risk.RiskFeatureVector;
import com.txnflow.risk.RiskAssessmentPolicy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class TransferService {
    private static final Logger log = LoggerFactory.getLogger(TransferService.class);
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999999.9999");
    private static final String SUPPORTED_CURRENCY = "INR";

    private final AccountRepository accounts;
    private final FinancialTransactionRepository transactions;
    private final IdempotencyRepository idempotency;
    private final LedgerRepository ledger;
    private final AuditRepository audit;
    private final RiskReviewRepository reviewHistory;
    private final OperatorAuthorizationService operatorAuthorization;
    private final TransferFaultProbe faultProbe;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate featureSnapshotTemplate;
    private final RiskFeatureService riskFeatures;
    private final RiskScoringClient riskClient;
    private final ObjectMapper objectMapper;
    private final double mediumThreshold;
    private final double highThreshold;
    private final int staleAssessmentSeconds;
    private final int maxRiskAttempts;
    private final int maxRecoveryAttempts;
    private final long retryBackoffMillis;

    public TransferService(AccountRepository accounts, FinancialTransactionRepository transactions,
                           IdempotencyRepository idempotency, LedgerRepository ledger, AuditRepository audit,
                           RiskReviewRepository reviewHistory, OperatorAuthorizationService operatorAuthorization,
                           TransferFaultProbe faultProbe, PlatformTransactionManager transactionManager,
                           RiskFeatureService riskFeatures, RiskScoringClient riskClient, ObjectMapper objectMapper,
                           @Value("${txnflow.risk.medium-threshold:0.55}") double mediumThreshold,
                           @Value("${txnflow.risk.high-threshold:0.90}") double highThreshold,
                           @Value("${txnflow.risk.stale-assessment-seconds:30}") int staleAssessmentSeconds) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.idempotency = idempotency;
        this.ledger = ledger;
        this.audit = audit;
        this.reviewHistory = reviewHistory;
        this.operatorAuthorization = operatorAuthorization;
        this.faultProbe = faultProbe;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.featureSnapshotTemplate = new TransactionTemplate(transactionManager);
        this.featureSnapshotTemplate.setReadOnly(true);
        this.featureSnapshotTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.riskFeatures = riskFeatures;
        this.riskClient = riskClient;
        this.objectMapper = objectMapper;
        if (!(0 <= mediumThreshold && mediumThreshold < highThreshold && highThreshold <= 1))
            throw new IllegalArgumentException("Risk thresholds must satisfy 0 <= medium < high <= 1");
        this.mediumThreshold = mediumThreshold;
        this.highThreshold = highThreshold;
        this.staleAssessmentSeconds = staleAssessmentSeconds;
        this.maxRiskAttempts = 3;
        this.maxRecoveryAttempts = 3;
        this.retryBackoffMillis = 100;
    }

    public TransferResult transfer(long authenticatedUserId, String idempotencyKey, TransferRequest request) {
        BigDecimal amount = normalizeAmount(request.amount());
        validateRequest(idempotencyKey, request, amount);
        // Check ownership before idempotency lookup/replay, risk assessment, or any writes.
        if (accounts.findOwnedById(request.senderAccountId(), authenticatedUserId).isEmpty())
            throw new AccountNotFoundException();
        if (accounts.findById(request.receiverAccountId()).isEmpty()) throw new AccountNotFoundException();
        String deviceHash = hashDevice(request.deviceId());
        byte[] requestHash = hashRequest(request, amount, deviceHash);
        long transactionId;
        boolean newlyClaimed = true;
        try {
            transactionId = transactionTemplate.execute(status -> {
                // The transaction row has two account foreign keys. InnoDB checks them in
                // sender/receiver column order, which is reversed for opposing transfers.
                // Taking both parent locks in the same order before that INSERT prevents
                // FK shared-lock upgrades from forming a cycle in this claim transaction.
                lockAccountsInOrder(request.senderAccountId(), request.receiverAccountId());
                long id = transactions.createPending(request.senderAccountId(), request.receiverAccountId(),
                        amount, request.currency(), deviceHash);
                idempotency.create(idempotencyKey, id, requestHash);
                audit.record(id, "TRANSFER_REQUESTED", Map.of(
                        "senderAccountId", request.senderAccountId(),
                        "receiverAccountId", request.receiverAccountId(),
                        "amount", amount.toPlainString(), "currency", request.currency()));
                return id;
            });
        } catch (DuplicateKeyException duplicate) {
            transactionId = findReplayTransactionId(idempotencyKey, requestHash);
            newlyClaimed = false;
        }
        return assessAndTransfer(idempotencyKey, transactionId, request, amount, deviceHash, !newlyClaimed);
    }

    private TransferResult assessAndTransfer(String key, long transactionId, TransferRequest request,
                                             BigDecimal amount, String deviceHash, boolean replayed) {
        FinancialTransaction existing = transactions.find(transactionId).orElseThrow(ConcurrencyConflictException::new);
        if (!"PENDING".equals(existing.financialStatus())) return new TransferResult(existing, replayed);
        if ("PENDING_REVIEW".equals(existing.riskStatus())) return new TransferResult(existing, true);
        if ("REVIEW_APPROVED".equals(existing.riskStatus()) || "ASSESSED".equals(existing.riskStatus())) {
            return completeApprovedReview(key, existing, request, amount, replayed);
        }
        RiskFeatureVector features;
        try {
            features = featureSnapshotTemplate.execute(status ->
                    riskFeatures.features(transactions.find(transactionId).orElseThrow(ConcurrencyConflictException::new), deviceHash));
            if (features == null) throw new RiskServiceUnavailableException();
        } catch (RuntimeException failure) {
            throw new RiskServiceUnavailableException(transactionId);
        }

        byte[] inputHash = riskInputHash(existing, features);
        byte[] claimToken = newClaimToken();
        if (transactions.claimRiskAssessment(transactionId, staleAssessmentSeconds, inputHash, maxRiskAttempts,
                claimToken, "INITIAL") != 1) {
            transactions.exhaustRiskRetries(transactionId, staleAssessmentSeconds, maxRiskAttempts);
            FinancialTransaction current = transactions.find(transactionId).orElseThrow(ConcurrencyConflictException::new);
            if ("RETRY_EXHAUSTED".equals(current.riskStatus()))
                throw new RiskServiceUnavailableException(transactionId, false);
            return new TransferResult(current, replayed);
        }
        auditRiskEvent(transactionId, "RISK_ASSESSMENT_STARTED", Map.of("riskStatus", "ASSESSING"));
        RiskScoreResponse response = null;
        RuntimeException assessmentFailure = null;
        int attempt = transactions.riskAttempts(transactionId);
        long started = System.nanoTime();
        try {
            response = riskClient.assess(new RiskScoreRequest("txnflow.risk.v1", transactionId, features));
            validateRiskResponse(response);
            reviewHistory.recordAttempt(transactionId, "INITIAL", null, "SUCCESS", (System.nanoTime() - started) / 1_000_000);
            log.info("event=risk_assessment outcome=success transactionId={} attempt={} latencyMs={}",
                    transactionId, attempt, (System.nanoTime() - started) / 1_000_000);
        } catch (RuntimeException failure) {
            response = null;
            assessmentFailure = failure;
            reviewHistory.recordAttempt(transactionId, "INITIAL", null, "FAILURE", (System.nanoTime() - started) / 1_000_000);
            log.warn("event=risk_assessment outcome=failure transactionId={} attempt={} latencyMs={} failureType={}",
                    transactionId, attempt, (System.nanoTime() - started) / 1_000_000,
                    failure.getClass().getSimpleName());
        }
        if (response == null) {
            RuntimeException failure = assessmentFailure == null ? new RiskServiceUnavailableException() : assessmentFailure;
            if (RiskAssessmentPolicy.retryable(failure) && attempt < maxRiskAttempts) {
                long delay = RiskAssessmentPolicy.retryDelayMillis(attempt, retryBackoffMillis);
                String metadata = riskFailureMetadata(failure);
                transactionTemplate.executeWithoutResult(status -> {
                    requireOne(transactions.scheduleRiskRetry(transactionId, metadata, inputHash, delay,
                            maxRiskAttempts, claimToken));
                    audit.record(transactionId, "RISK_RETRY_SCHEDULED", Map.of("attempt", attempt + 1,
                            "delayMillis", delay));
                });
                throw new RiskServiceUnavailableException(transactionId, true);
            }
            markRiskUnavailable(transactionId, failure, inputHash, true, claimToken);
            throw new RiskServiceUnavailableException(transactionId, false);
        }

        String riskLevel = levelFor(response.modelScore().doubleValue());
        if (!riskLevel.equals(response.riskLevel())) {
            markRiskUnavailable(transactionId, new IllegalArgumentException("Risk response policy mismatch"),
                    inputHash, true, claimToken);
            throw new RiskServiceUnavailableException(transactionId, false);
        }
        String riskStatus = RiskAssessmentPolicy.statusForScore(response.modelScore(), highThreshold);
        persistRiskAssessment(transactionId, response, riskStatus, inputHash, claimToken);
        if ("PENDING_REVIEW".equals(riskStatus)) {
            return new TransferResult(transactions.find(transactionId).orElseThrow(ConcurrencyConflictException::new), replayed);
        }

        try {
            FinancialTransaction result = transactionTemplate.execute(status -> executeFinancialTransfer(
                    key, transactionId, request, amount));
            return new TransferResult(result, replayed);
        } catch (RuntimeException failure) {
            FinancialTransaction persisted = transactions.find(transactionId).orElse(null);
            if (persisted != null && "SUCCESS".equals(persisted.financialStatus()))
                return new TransferResult(persisted, replayed);
            finishFailedTransfer(key, transactionId, failure);
            if (failure instanceof TxnFlowException known) throw known;
            throw new TransactionFailedException(failure);
        }
    }

    private TransferResult completeApprovedReview(String key, FinancialTransaction transaction,
                                                   TransferRequest request, BigDecimal amount, boolean replayed) {
        if (!"PENDING".equals(transaction.financialStatus()))
            return new TransferResult(transaction, true);
        try {
            FinancialTransaction result = transactionTemplate.execute(status -> executeFinancialTransfer(
                    key, transaction.transactionId(), request, amount));
            return new TransferResult(result, replayed);
        } catch (RuntimeException failure) {
            FinancialTransaction persisted = transactions.find(transaction.transactionId()).orElse(null);
            if (persisted != null && "SUCCESS".equals(persisted.financialStatus()))
                return new TransferResult(persisted, replayed);
            finishFailedTransfer(key, transaction.transactionId(), failure);
            if (failure instanceof TxnFlowException known) throw known;
            throw new TransactionFailedException(failure);
        }
    }

    public java.util.List<FinancialTransaction> pendingReviews() { return transactions.pendingReviews(200); }

    /** Risk-only background recovery. It never enters the financial transfer execution path. */
    @Scheduled(fixedDelayString = "${txnflow.risk.retry-poll-ms:5000}")
    public void retryDueRiskAssessments() {
        for (long transactionId : transactions.dueRiskRetries(20)) {
            try { retryRiskAssessment(transactionId); }
            catch (RuntimeException failure) {
                log.warn("event=risk_retry_worker outcome=failure transactionId={} failureType={}",
                        transactionId, failure.getClass().getSimpleName());
            }
        }
    }

    private void retryRiskAssessment(long transactionId) {
        FinancialTransaction transaction = transactions.find(transactionId).orElse(null);
        if (transaction == null || !"PENDING".equals(transaction.financialStatus())) return;
        String deviceHash = transactions.deviceHash(transactionId).orElse(null);
        RiskFeatureVector features = featureSnapshotTemplate.execute(status ->
                riskFeatures.features(transaction, deviceHash));
        if (features == null) return;
        byte[] inputHash = riskInputHash(transaction, features);
        byte[] claimToken = newClaimToken();
        if (transactions.claimDueRiskRetry(transactionId, inputHash, claimToken) != 1) return;
        auditRiskEvent(transactionId, "RISK_RETRY_STARTED", Map.of("attempt", transactions.riskAttempts(transactionId)));
        long started = System.nanoTime();
        try {
            RiskScoreResponse response = riskClient.assess(new RiskScoreRequest("txnflow.risk.v1", transactionId, features));
            validateRiskResponse(response);
            reviewHistory.recordAttempt(transactionId, "SCHEDULED_RETRY", null, "SUCCESS", (System.nanoTime() - started) / 1_000_000);
            String level = levelFor(response.modelScore().doubleValue());
            String status = RiskAssessmentPolicy.statusForScore(response.modelScore(), highThreshold);
            persistRiskAssessment(transactionId, response, status, inputHash, claimToken);
            auditRiskEvent(transactionId, "RISK_RETRY_SUCCEEDED", Map.of("riskStatus", status));
        } catch (RuntimeException failure) {
            reviewHistory.recordAttempt(transactionId, "SCHEDULED_RETRY", null, "FAILURE", (System.nanoTime() - started) / 1_000_000);
            int attempts = transactions.riskAttempts(transactionId);
            boolean transientFailure = RiskAssessmentPolicy.retryable(failure);
            long delay = RiskAssessmentPolicy.retryDelayMillis(attempts, retryBackoffMillis);
            transactionTemplate.executeWithoutResult(status -> {
                if (transientFailure && attempts < maxRiskAttempts) {
                    requireOne(transactions.scheduleRiskRetry(transactionId, riskFailureMetadata(failure),
                            inputHash, delay, maxRiskAttempts, claimToken));
                    audit.record(transactionId, "RISK_RETRY_SCHEDULED", Map.of("attempt", attempts + 1,
                            "delayMillis", delay));
                } else {
                    markRiskUnavailable(transactionId, failure, inputHash, true, claimToken);
                }
            });
        }
    }

    public FinancialTransaction resolveReview(long transactionId, TxnFlowOidcUser operator,
                                              String decision, String note) {
        operatorAuthorization.requireOperator(operator);
        long actorUserId = operator.userId();
        if (note == null || note.isBlank() || note.length() > 500)
            throw new IllegalArgumentException("A review note of 1 to 500 characters is required");
        if (!decision.equals("APPROVED") && !decision.equals("REJECTED"))
            throw new IllegalArgumentException("Decision must be APPROVED or REJECTED");
        FinancialTransaction before = transactions.find(transactionId).orElseThrow(ConcurrencyConflictException::new);
        if (decision.equals("APPROVED") && "REVIEW_APPROVED".equals(before.riskStatus())) {
            String existingKey = idempotency.keyForTransaction(transactionId).orElseThrow(ConcurrencyConflictException::new);
            TransferRequest existingRequest = new TransferRequest(before.senderAccountId(), before.receiverAccountId(),
                    before.amount(), before.currency());
            return completeApprovedReview(existingKey, before, existingRequest, before.amount(), true).transaction();
        }
        transactionTemplate.executeWithoutResult(status -> {
            requireOne(transactions.resolveReview(transactionId, decision));
            // Persist review history and the shared audit record atomically with the decision.
            reviewHistory.record(transactionId, actorUserId, decision, note);
            audit.record(transactionId, "RISK_REVIEW_" + decision,
                    Map.of("reviewer", Long.toString(actorUserId), "decision", decision, "note", note), actorUserId);
        });
        FinancialTransaction resolved = transactions.find(transactionId).orElseThrow(ConcurrencyConflictException::new);
        if (decision.equals("APPROVED")) {
            String key = idempotency.keyForTransaction(transactionId).orElseThrow(ConcurrencyConflictException::new);
            TransferRequest request = new TransferRequest(resolved.senderAccountId(), resolved.receiverAccountId(),
                    resolved.amount(), resolved.currency());
            return completeApprovedReview(key, resolved, request, resolved.amount(), true).transaction();
        }
        return resolved;
    }

    /** Reassesses risk only. A later replay with the original idempotency key may execute the transfer. */
    public FinancialTransaction recoverRiskAssessment(long transactionId, TxnFlowOidcUser operator, String note) {
        operatorAuthorization.requireOperator(operator);
        if (note == null || note.isBlank() || note.length() > 500)
            throw new IllegalArgumentException("A recovery note of 1 to 500 characters is required");
        long actorUserId = operator.userId();
        FinancialTransaction transaction = transactions.find(transactionId)
                .orElseThrow(ConcurrencyConflictException::new);
        if (!"PENDING".equals(transaction.financialStatus())) throw new ConcurrencyConflictException();

        byte[] claimHash = riskInputHash(transaction, null);
        byte[] claimToken = newClaimToken();
        transactionTemplate.executeWithoutResult(status -> {
            requireOne(transactions.claimOperatorRecovery(transactionId, claimHash, claimToken,
                    actorUserId, staleAssessmentSeconds, maxRecoveryAttempts));
            int attempt = transactions.recoveryAttempts(transactionId);
            audit.record(transactionId, "RISK_RECOVERY_STARTED",
                    Map.of("actorUserId", actorUserId, "attempt", attempt, "note", note), actorUserId);
        });

        long started = System.nanoTime();
        String deviceHash;
        RiskFeatureVector features;
        try {
            deviceHash = transactions.deviceHash(transactionId).orElse(null);
            features = featureSnapshotTemplate.execute(status -> riskFeatures.features(transaction, deviceHash));
            if (features == null) throw new RiskServiceUnavailableException();
        } catch (RuntimeException failure) {
            long latency = (System.nanoTime() - started) / 1_000_000;
            transactionTemplate.executeWithoutResult(status -> {
                reviewHistory.recordAttempt(transactionId, "OPERATOR_RECOVERY", actorUserId, "FAILURE", latency);
                int changed = transactions.markRiskUnavailable(transactionId, riskFailureMetadata(failure),
                        claimHash, true, claimToken);
                audit.record(transactionId, changed == 1 ? "RISK_RECOVERY_FAILED" : "RISK_RECOVERY_RESULT_DISCARDED",
                        Map.of("actorUserId", actorUserId, "reason", safeRiskReason(failure),
                                "attempt", transactions.recoveryAttempts(transactionId), "note", note), actorUserId);
            });
            throw new RiskServiceUnavailableException(transactionId, false);
        }
        byte[] inputHash = riskInputHash(transaction, features);
        if (transactions.updateRiskClaimInputHash(transactionId, claimToken, inputHash) != 1) {
            audit.record(transactionId, "RISK_RECOVERY_RESULT_DISCARDED",
                    Map.of("actorUserId", actorUserId, "reason", "STALE_CLAIM", "note", note), actorUserId);
            return transactions.find(transactionId).orElseThrow(ConcurrencyConflictException::new);
        }

        RiskScoreResponse response;
        try {
            response = riskClient.assess(new RiskScoreRequest("txnflow.risk.v1", transactionId, features));
            validateRiskResponse(response);
        } catch (RuntimeException failure) {
            long latency = (System.nanoTime() - started) / 1_000_000;
            transactionTemplate.executeWithoutResult(status -> {
                reviewHistory.recordAttempt(transactionId, "OPERATOR_RECOVERY", actorUserId, "FAILURE", latency);
                int changed = transactions.markRiskUnavailable(transactionId, riskFailureMetadata(failure),
                        inputHash, true, claimToken);
                audit.record(transactionId, changed == 1 ? "RISK_RECOVERY_FAILED" : "RISK_RECOVERY_RESULT_DISCARDED",
                        Map.of("actorUserId", actorUserId, "reason", safeRiskReason(failure),
                                "attempt", transactions.recoveryAttempts(transactionId), "note", note), actorUserId);
            });
            throw new RiskServiceUnavailableException(transactionId, false);
        }

        String riskStatus = RiskAssessmentPolicy.statusForScore(response.modelScore(), highThreshold);
        long latency = (System.nanoTime() - started) / 1_000_000;
        try {
            transactionTemplate.executeWithoutResult(status -> {
                reviewHistory.recordAttempt(transactionId, "OPERATOR_RECOVERY", actorUserId, "SUCCESS", latency);
                requireOne(transactions.saveRiskAssessment(transactionId, riskStatus, response.modelScore(),
                        response.riskLevel(), riskMetadata(response), inputHash, claimToken));
                audit.record(transactionId, "RISK_RECOVERY_SUCCEEDED",
                        Map.of("actorUserId", actorUserId, "riskStatus", riskStatus,
                                "riskLevel", response.riskLevel(), "attempt", transactions.recoveryAttempts(transactionId),
                                "note", note),
                        actorUserId);
                audit.record(transactionId, "HIGH".equals(response.riskLevel())
                                ? "RISK_REVIEW_REQUIRED" : "RISK_ASSESSED",
                        Map.of("modelVersion", response.modelVersion(), "riskLevel", response.riskLevel(),
                                "modelScore", response.modelScore().toPlainString(),
                                "policyDecision", response.policyDecision()), actorUserId);
            });
        } catch (ConcurrencyConflictException staleClaim) {
            transactionTemplate.executeWithoutResult(status -> {
                reviewHistory.recordAttempt(transactionId, "OPERATOR_RECOVERY", actorUserId, "FAILURE", latency);
                audit.record(transactionId, "RISK_RECOVERY_RESULT_DISCARDED",
                        Map.of("actorUserId", actorUserId, "reason", "STALE_CLAIM"), actorUserId);
            });
        }
        return transactions.find(transactionId).orElseThrow(ConcurrencyConflictException::new);
    }

    private FinancialTransaction executeFinancialTransfer(String key, long transactionId,
                                                            TransferRequest request, BigDecimal amount) {
        long firstId = Math.min(request.senderAccountId(), request.receiverAccountId());
        long secondId = Math.max(request.senderAccountId(), request.receiverAccountId());
        Account first = accounts.lockById(firstId).orElseThrow(AccountNotFoundException::new);
        Account second = accounts.lockById(secondId).orElseThrow(AccountNotFoundException::new);
        Account sender = first.accountId() == request.senderAccountId() ? first : second;
        Account receiver = first.accountId() == request.receiverAccountId() ? first : second;
        validateAccount(sender, request.currency());
        validateAccount(receiver, request.currency());
        if (sender.balance().compareTo(amount) < 0) throw new InsufficientBalanceException();

        requireOne(transactions.claimFinancialProcessing(transactionId));
        audit.record(transactionId, "TRANSFER_PROCESSING", Map.of("lockOrder", new long[]{firstId, secondId}));
        BigDecimal senderBalance = sender.balance().subtract(amount).setScale(4, RoundingMode.UNNECESSARY);
        BigDecimal receiverBalance = receiver.balance().add(amount).setScale(4, RoundingMode.UNNECESSARY);
        requireOne(accounts.updateBalance(sender.accountId(), senderBalance));
        faultProbe.afterSenderDebit();
        requireOne(accounts.updateBalance(receiver.accountId(), receiverBalance));
        ledger.post(transactionId, sender.accountId(), "DEBIT", amount, request.currency());
        ledger.post(transactionId, receiver.accountId(), "CREDIT", amount, request.currency());
        requireOne(transactions.setStatus(transactionId, "SUCCESS"));
        requireOne(idempotency.setStatus(key, "COMPLETED"));
        audit.record(transactionId, "TRANSFER_SUCCEEDED", Map.of(
                "senderAccountId", sender.accountId(), "receiverAccountId", receiver.accountId(),
                "amount", amount.toPlainString(), "currency", request.currency()));
        return transactions.find(transactionId).orElseThrow(TransactionFailedException::new);
    }

    private void finishFailedTransfer(String key, long transactionId, RuntimeException failure) {
        boolean businessFailure = failure instanceof TxnFlowException;
        String financialStatus = businessFailure ? "FAILED" : "ROLLED_BACK";
        String eventType = businessFailure ? "TRANSFER_REJECTED" : "TRANSFER_ROLLED_BACK";
        String reason = businessFailure ? failure.getClass().getSimpleName() : "INTERNAL_FAILURE";
        transactionTemplate.executeWithoutResult(status -> {
            transactions.setStatus(transactionId, financialStatus);
            idempotency.setStatus(key, "REJECTED");
            audit.record(transactionId, eventType, Map.of("reason", reason));
        });
    }

    private TransferResult replay(String key, byte[] requestHash) {
        long transactionId = findReplayTransactionId(key, requestHash);
        FinancialTransaction transaction = transactions.find(transactionId)
                .orElseThrow(ConcurrencyConflictException::new);
        return new TransferResult(transaction, true);
    }

    private long findReplayTransactionId(String key, byte[] requestHash) {
        IdempotencyRecord existing = idempotency.find(key).orElseThrow(ConcurrencyConflictException::new);
        if (!MessageDigest.isEqual(existing.requestHash(), requestHash)) throw new IdempotencyConflictException();
        return existing.transactionId();
    }

    private void validateRiskResponse(RiskScoreResponse response) {
        if (response == null || !"txnflow.risk.v1".equals(response.schemaVersion()) ||
                !"ASSESSED".equals(response.assessmentStatus()) || response.modelScore() == null ||
                !Double.isFinite(response.modelScore().doubleValue()) || response.modelScore().signum() < 0 ||
                response.modelScore().compareTo(BigDecimal.ONE) > 0 || response.modelVersion() == null ||
                response.modelVersion().isBlank() || response.signals() == null ||
                !"UNCALIBRATED_MODEL_SCORE".equals(response.scoreInterpretation())) {
            throw new InvalidRiskResponseException();
        }
        String expectedLevel = levelFor(response.modelScore().doubleValue());
        String expectedDecision = "HIGH".equals(expectedLevel) ? "REVIEW" : "PROCEED";
        if (!expectedLevel.equals(response.riskLevel()) || !expectedDecision.equals(response.policyDecision()))
            throw new InvalidRiskResponseException();
    }

    private String levelFor(double score) {
        if (score >= highThreshold) return "HIGH";
        if (score >= mediumThreshold) return "MEDIUM";
        return "LOW";
    }

    private void persistRiskAssessment(long transactionId, RiskScoreResponse response, String riskStatus,
                                       byte[] inputHash, byte[] claimToken) {
        String metadata;
        try { metadata = riskMetadata(response); }
        catch (RuntimeException failure) {
            markRiskUnavailable(transactionId, failure, inputHash, true, claimToken);
            throw new RiskServiceUnavailableException(transactionId);
        }
        transactionTemplate.executeWithoutResult(status -> {
            requireOne(transactions.saveRiskAssessment(transactionId, riskStatus,
                    response.modelScore(), response.riskLevel(), metadata, inputHash, claimToken));
            audit.record(transactionId, "HIGH".equals(response.riskLevel())
                            ? "RISK_REVIEW_REQUIRED" : "RISK_ASSESSED",
                    Map.of("modelVersion", response.modelVersion(), "riskLevel", response.riskLevel(),
                            "modelScore", response.modelScore().toPlainString(),
                            "policyDecision", response.policyDecision()));
        });
    }

    private String riskMetadata(RiskScoreResponse response) {
        try {
            return objectMapper.writeValueAsString(Map.of("modelVersion", response.modelVersion(),
                    "policyDecision", response.policyDecision(), "scoreInterpretation", response.scoreInterpretation(),
                    "signals", response.signals()));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not serialize validated risk metadata", failure);
        }
    }

    private byte[] riskInputHash(FinancialTransaction transaction, RiskFeatureVector features) {
        try {
            String material = transaction.transactionId() + "|" + transaction.senderAccountId() + "|" +
                    transaction.receiverAccountId() + "|" + transaction.amount().toPlainString() + "|" +
                    transaction.currency() + "|" + objectMapper.writeValueAsString(features);
            return MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) { throw new IllegalStateException("Could not fingerprint risk inputs", ex); }
    }

    private boolean markRiskUnavailable(long transactionId, Exception failure, byte[] inputHash,
                                        boolean exhausted, byte[] claimToken) {
        String safeReason = safeRiskReason(failure);
        String metadata = riskFailureMetadata(failure);
        Boolean didChange = transactionTemplate.execute(status -> {
            int updated = transactions.markRiskUnavailable(transactionId, metadata, inputHash, exhausted, claimToken);
            if (updated == 1) audit.record(transactionId, exhausted ? "RISK_RETRIES_EXHAUSTED" : "RISK_UNAVAILABLE",
                    Map.of("reason", safeReason));
            return updated == 1;
        });
        if (exhausted) log.warn("event=risk_retries_exhausted transactionId={}", transactionId);
        return Boolean.TRUE.equals(didChange);
    }

    private String riskFailureMetadata(Exception failure) {
        String reason = safeRiskReason(failure);
        try { return objectMapper.writeValueAsString(Map.of("reason", reason)); }
        catch (JsonProcessingException ignored) { return "{\"reason\":\"ASSESSMENT_FAILURE\"}"; }
    }

    private String safeRiskReason(Exception failure) {
        return failure instanceof InvalidRiskResponseException ? "INVALID_RESPONSE" :
                failure instanceof RiskServiceUnavailableException ? "SERVICE_UNAVAILABLE" : "ASSESSMENT_FAILURE";
    }

    private static byte[] newClaimToken() {
        UUID id = UUID.randomUUID();
        return java.nio.ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits()).array();
    }

    private void auditRiskEvent(long transactionId, String eventType, Map<String, Object> details) {
        transactionTemplate.executeWithoutResult(status -> audit.record(transactionId, eventType, details));
    }

    private static void validateAccount(Account account, String currency) {
        if (!"ACTIVE".equals(account.status())) throw new AccountInactiveException();
        if (!SUPPORTED_CURRENCY.equals(account.currency()) || !currency.equals(account.currency()))
            throw new UnsupportedCurrencyException();
    }

    private static void validateRequest(String key, TransferRequest request, BigDecimal amount) {
        if (key == null || key.isBlank() || key.length() > 128) throw new InvalidIdempotencyKeyException();
        if (request.senderAccountId().equals(request.receiverAccountId())) throw new SelfTransferException();
        if (!SUPPORTED_CURRENCY.equals(request.currency())) throw new UnsupportedCurrencyException();
        if (amount.signum() <= 0 || amount.compareTo(MAX_AMOUNT) > 0) throw new InvalidAmountException();
    }

    private static BigDecimal normalizeAmount(BigDecimal raw) {
        if (raw == null) throw new InvalidAmountException();
        try {
            BigDecimal value = raw.setScale(4, RoundingMode.UNNECESSARY);
            if (value.signum() <= 0 || value.compareTo(MAX_AMOUNT) > 0) throw new InvalidAmountException();
            return value;
        } catch (ArithmeticException ex) {
            throw new InvalidAmountException();
        }
    }

    private static byte[] hashRequest(TransferRequest request, BigDecimal amount, String deviceHash) {
        String canonical = request.senderAccountId() + "|" + request.receiverAccountId() + "|" +
                amount.toPlainString() + "|" + request.currency() + "|" + (deviceHash == null ? "" : deviceHash);
        try {
            return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private static String hashDevice(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(deviceId.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private static void requireOne(int changed) {
        if (changed != 1) throw new ConcurrencyConflictException();
    }

    private void lockAccountsInOrder(long accountA, long accountB) {
        long firstId = Math.min(accountA, accountB);
        long secondId = Math.max(accountA, accountB);
        accounts.lockById(firstId).orElseThrow(AccountNotFoundException::new);
        accounts.lockById(secondId).orElseThrow(AccountNotFoundException::new);
    }
}
