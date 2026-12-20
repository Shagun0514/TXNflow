package com.txnflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.txnflow.dto.TransferRequest;
import com.txnflow.exception.AccountNotFoundException;
import com.txnflow.repository.AccountRepository;
import com.txnflow.repository.AuditRepository;
import com.txnflow.repository.FinancialTransactionRepository;
import com.txnflow.repository.IdempotencyRepository;
import com.txnflow.repository.LedgerRepository;
import com.txnflow.repository.RiskReviewRepository;
import com.txnflow.risk.RiskFeatureService;
import com.txnflow.risk.RiskScoringClient;
import com.txnflow.service.TransferFaultProbe;
import com.txnflow.service.TransferService;
import com.txnflow.service.OperatorAuthorizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransferOwnershipTest {
    @Mock AccountRepository accounts;
    @Mock FinancialTransactionRepository transactions;
    @Mock IdempotencyRepository idempotency;
    @Mock LedgerRepository ledger;
    @Mock AuditRepository audit;
    @Mock RiskReviewRepository reviewHistory;
    @Mock TransferFaultProbe faultProbe;
    @Mock PlatformTransactionManager transactionManager;
    @Mock RiskFeatureService riskFeatures;
    @Mock RiskScoringClient riskClient;
    @Mock OperatorAuthorizationService operatorAuthorization;

    @Test
    void senderOwnershipIsCheckedBeforeReplayRiskOrFinancialSideEffects() {
        var service = new TransferService(accounts, transactions, idempotency, ledger, audit, reviewHistory,
                operatorAuthorization, faultProbe, transactionManager, riskFeatures, riskClient,
                new ObjectMapper(), 0.55, 0.90, 30);
        var request = new TransferRequest(10L, 11L, new BigDecimal("5.00"), "INR");
        when(accounts.findOwnedById(10, 7)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.transfer(7, "some-existing-key", request))
                .isInstanceOf(AccountNotFoundException.class);

        verify(accounts).findOwnedById(10, 7);
        verifyNoInteractions(transactions, idempotency, ledger, audit, reviewHistory,
                riskFeatures, riskClient, faultProbe, transactionManager);
    }
}
