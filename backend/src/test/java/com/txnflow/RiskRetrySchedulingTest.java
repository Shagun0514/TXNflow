package com.txnflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.txnflow.model.FinancialTransaction;
import com.txnflow.repository.AccountRepository;
import com.txnflow.repository.AuditRepository;
import com.txnflow.repository.FinancialTransactionRepository;
import com.txnflow.repository.IdempotencyRepository;
import com.txnflow.repository.LedgerRepository;
import com.txnflow.repository.RiskReviewRepository;
import com.txnflow.risk.InvalidRiskResponseException;
import com.txnflow.risk.RiskFeatureService;
import com.txnflow.risk.RiskFeatureVector;
import com.txnflow.risk.RiskScoreResponse;
import com.txnflow.risk.RiskScoringClient;
import com.txnflow.risk.RiskServiceUnavailableException;
import com.txnflow.service.OperatorAuthorizationService;
import com.txnflow.service.TransferFaultProbe;
import com.txnflow.service.TransferService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RiskRetrySchedulingTest {
    @Mock AccountRepository accounts;
    @Mock FinancialTransactionRepository transactions;
    @Mock IdempotencyRepository idempotency;
    @Mock LedgerRepository ledger;
    @Mock AuditRepository audit;
    @Mock RiskReviewRepository reviews;
    @Mock OperatorAuthorizationService operatorAuthorization;
    @Mock TransferFaultProbe faultProbe;
    @Mock PlatformTransactionManager transactionManager;
    @Mock RiskFeatureService riskFeatures;
    @Mock RiskScoringClient riskClient;

    private TransferService service;
    private final FinancialTransaction pending = new FinancialTransaction(44, 10, 11,
            new BigDecimal("5.0000"), "INR", "PENDING", "UNAVAILABLE", null, null,
            "{\"reason\":\"SERVICE_UNAVAILABLE\"}", Instant.parse("2026-01-01T00:00:00Z"));
    private final RiskFeatureVector features = new RiskFeatureVector(1, 1, 0, 0, 0, 0, 0, 0,
            0, 10, 0, 1, 0, 0, 1, 0);

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());
        doNothing().when(transactionManager).commit(any());
        service = new TransferService(accounts, transactions, idempotency, ledger, audit, reviews,
                operatorAuthorization, faultProbe, transactionManager, riskFeatures, riskClient,
                new ObjectMapper(), 0.55, 0.90, 30);
        when(transactions.dueRiskRetries(20)).thenReturn(List.of(44L));
        when(transactions.find(44L)).thenReturn(Optional.of(pending));
        when(transactions.deviceHash(44L)).thenReturn(Optional.empty());
        when(riskFeatures.features(pending, null)).thenReturn(features);
    }

    @Test
    void transientFailureSchedulesBoundedRetryAndNeverExecutesFinancialTransfer() {
        when(transactions.claimDueRiskRetry(eq(44L), any(byte[].class), any(byte[].class))).thenReturn(1);
        when(transactions.riskAttempts(44L)).thenReturn(2);
        when(riskClient.assess(any())).thenThrow(new RiskServiceUnavailableException());
        when(transactions.scheduleRiskRetry(eq(44L), anyString(), any(byte[].class), eq(200L), eq(3), any(byte[].class))).thenReturn(1);

        service.retryDueRiskAssessments();

        verify(transactions).scheduleRiskRetry(eq(44L), anyString(), any(byte[].class), eq(200L), eq(3), any(byte[].class));
        verify(audit).record(eq(44L), eq("RISK_RETRY_SCHEDULED"), any());
        verify(accounts, never()).lockById(anyLong());
        verifyNoInteractions(ledger, idempotency, faultProbe);
    }

    @Test
    void invalidRiskResponseIsNotScheduledAsTransient() {
        when(transactions.claimDueRiskRetry(eq(44L), any(byte[].class), any(byte[].class))).thenReturn(1);
        when(transactions.riskAttempts(44L)).thenReturn(1);
        when(riskClient.assess(any())).thenThrow(new InvalidRiskResponseException());
        when(transactions.markRiskUnavailable(eq(44L), anyString(), any(byte[].class), eq(true), any(byte[].class))).thenReturn(1);

        service.retryDueRiskAssessments();

        verify(transactions, never()).scheduleRiskRetry(eq(44L), anyString(), any(byte[].class), any(Long.class), eq(3), any(byte[].class));
        verify(transactions).markRiskUnavailable(eq(44L), anyString(), any(byte[].class), eq(true), any(byte[].class));
        verify(accounts, never()).lockById(anyLong());
        verifyNoInteractions(ledger, idempotency, faultProbe);
    }

    @Test
    void competingWorkerThatLosesAtomicClaimDoesNotCallRiskService() {
        when(transactions.claimDueRiskRetry(eq(44L), any(byte[].class), any(byte[].class))).thenReturn(0);

        service.retryDueRiskAssessments();

        verifyNoInteractions(riskClient, ledger, idempotency, faultProbe);
        verify(accounts, never()).lockById(anyLong());
    }

    @Test
    void successfulScheduledAssessmentPersistsRiskOnlyAndDoesNotExecuteTransfer() {
        when(transactions.claimDueRiskRetry(eq(44L), any(byte[].class), any(byte[].class))).thenReturn(1);
        when(transactions.riskAttempts(44L)).thenReturn(2);
        when(riskClient.assess(any())).thenReturn(new RiskScoreResponse("txnflow.risk.v1", "ASSESSED",
                new BigDecimal("0.20"), "LOW", "PROCEED", "unit-model", List.of(),
                "UNCALIBRATED_MODEL_SCORE"));
        when(transactions.saveRiskAssessment(eq(44L), eq("ASSESSED"), eq(new BigDecimal("0.20")),
                eq("LOW"), anyString(), any(byte[].class), any(byte[].class))).thenReturn(1);

        service.retryDueRiskAssessments();

        verify(transactions).saveRiskAssessment(eq(44L), eq("ASSESSED"), eq(new BigDecimal("0.20")),
                eq("LOW"), anyString(), any(byte[].class), any(byte[].class));
        verify(accounts, never()).lockById(anyLong());
        verifyNoInteractions(ledger, idempotency, faultProbe);
    }
}
