package com.txnflow.service;

import com.txnflow.dto.CreateAccountRequest;
import com.txnflow.exception.ResourceNotFoundException;
import com.txnflow.exception.AccountNotFoundException;
import com.txnflow.model.Account;
import com.txnflow.repository.AccountRepository;
import com.txnflow.repository.AuditRepository;
import com.txnflow.repository.OpeningBalanceRepository;
import com.txnflow.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

@Service
public class AccountService {
    private final AccountRepository accounts;
    private final UserRepository users;
    private final OpeningBalanceRepository openingBalances;
    private final AuditRepository audit;
    private final TransactionTemplate transactionTemplate;
    public AccountService(AccountRepository accounts, UserRepository users, OpeningBalanceRepository openingBalances,
                          AuditRepository audit, PlatformTransactionManager transactionManager) {
        this.accounts = accounts; this.users = users; this.openingBalances = openingBalances; this.audit = audit;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public Account create(CreateAccountRequest request, long authenticatedUserId) {
        if (request.userId() != authenticatedUserId) throw new ResourceNotFoundException("User not found");
        try { return transactionTemplate.execute(status -> {
            if (users.findById(authenticatedUserId).isEmpty()) throw new ResourceNotFoundException("User not found");
            Account account = accounts.create(authenticatedUserId, request.currency());
            openingBalances.recordZero(account.accountId(), account.currency());
            audit.record(null, "ACCOUNT_CREATED", Map.of("accountId", account.accountId(),
                    "currency", account.currency(), "openingBalance", "0.0000"));
            return account;
        }); }
        catch (DataIntegrityViolationException ex) { throw new ResourceNotFoundException("User not found"); }
    }

    public Account get(long accountId, long authenticatedUserId) {
        return accounts.findOwnedById(accountId, authenticatedUserId).orElseThrow(AccountNotFoundException::new);
    }
}
