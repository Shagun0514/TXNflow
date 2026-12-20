package com.txnflow;

import com.txnflow.dto.CreateAccountRequest;
import com.txnflow.exception.AccountNotFoundException;
import com.txnflow.exception.ResourceNotFoundException;
import com.txnflow.repository.AccountRepository;
import com.txnflow.repository.AuditRepository;
import com.txnflow.repository.FinancialTransactionRepository;
import com.txnflow.repository.OpeningBalanceRepository;
import com.txnflow.repository.UserRepository;
import com.txnflow.model.FinancialTransaction;
import com.txnflow.service.AccountService;
import com.txnflow.service.TransactionReadService;
import com.txnflow.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Optional;
import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OwnershipAuthorizationTest {
    @Mock AccountRepository accounts;
    @Mock UserRepository users;
    @Mock OpeningBalanceRepository openingBalances;
    @Mock AuditRepository audit;
    @Mock PlatformTransactionManager transactionManager;
    @Mock FinancialTransactionRepository transactions;

    @Test
    void accountReadForAnotherOwnerReturnsNotFound() {
        when(accounts.findOwnedById(90, 7)).thenReturn(Optional.empty());
        var service = new AccountService(accounts, users, openingBalances, audit, transactionManager);

        assertThatThrownBy(() -> service.get(90, 7)).isInstanceOf(AccountNotFoundException.class);

        verify(accounts).findOwnedById(90, 7);
    }

    @Test
    void accountCreationCannotSelectAnotherUser() {
        var service = new AccountService(accounts, users, openingBalances, audit, transactionManager);

        assertThatThrownBy(() -> service.create(new CreateAccountRequest(99L, "INR"), 7))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(accounts, users, openingBalances, audit, transactionManager);
    }

    @Test
    void userReadCannotEnumerateAnotherUser() {
        var service = new UserService(users);

        assertThatThrownBy(() -> service.get(99, 7)).isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(users);
    }

    @Test
    void transactionReadForNonParticipantReturnsNotFound() {
        when(transactions.findOwnedByParticipant(120, 7)).thenReturn(Optional.empty());
        var service = new TransactionReadService(transactions);

        assertThatThrownBy(() -> service.get(120, 7)).isInstanceOf(ResourceNotFoundException.class);

        verify(transactions).findOwnedByParticipant(120, 7);
    }

    @Test
    void participatingOwnerGetsOnlyCustomerTransactionFields() {
        when(transactions.findOwnedByParticipant(120, 7)).thenReturn(Optional.of(new FinancialTransaction(
                120, 90, 91, new BigDecimal("2.50"), "INR", "SUCCESS", "ASSESSED",
                new BigDecimal("0.05"), "LOW", "{\"internal\":true}", Instant.EPOCH)));
        var result = new TransactionReadService(transactions).get(120, 7);

        org.assertj.core.api.Assertions.assertThat(result.transactionId()).isEqualTo(120);
        org.assertj.core.api.Assertions.assertThat(result.amount()).isEqualByComparingTo("2.50");
        org.assertj.core.api.Assertions.assertThat(result.toString()).doesNotContain("risk");
    }
}
