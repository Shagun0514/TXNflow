package com.txnflow.service;

import com.txnflow.dto.BalanceAdjustmentRequest;
import com.txnflow.exception.AccountInactiveException;
import com.txnflow.exception.AccountNotFoundException;
import com.txnflow.exception.InsufficientBalanceException;
import com.txnflow.exception.InvalidAmountException;
import com.txnflow.exception.UnsupportedCurrencyException;
import com.txnflow.model.Account;
import com.txnflow.model.TxnFlowOidcUser;
import com.txnflow.repository.AccountRepository;
import com.txnflow.repository.AuditRepository;
import com.txnflow.repository.BalanceAdjustmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

@Service
public class BalanceAdjustmentService {
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999999.9999");
    private static final String CURRENCY = "INR";
    private final AccountRepository accounts;
    private final BalanceAdjustmentRepository adjustments;
    private final AuditRepository audit;
    private final OperatorAuthorizationService authorization;
    private final TransactionTemplate transactionTemplate;

    public BalanceAdjustmentService(AccountRepository accounts, BalanceAdjustmentRepository adjustments,
                                    AuditRepository audit, OperatorAuthorizationService authorization,
                                    PlatformTransactionManager transactionManager) {
        this.accounts = accounts; this.adjustments = adjustments; this.audit = audit;
        this.authorization = authorization; this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public Account deposit(long accountId, TxnFlowOidcUser operator, BalanceAdjustmentRequest request) {
        return adjust(accountId, operator, request, "DEPOSIT");
    }

    public Account withdraw(long accountId, TxnFlowOidcUser operator, BalanceAdjustmentRequest request) {
        return adjust(accountId, operator, request, "WITHDRAWAL");
    }

    private Account adjust(long accountId, TxnFlowOidcUser operator, BalanceAdjustmentRequest request, String type) {
        authorization.requireOperator(operator);
        long actorUserId = operator.userId();
        BigDecimal amount = normalizeAmount(request.amount());
        if (!CURRENCY.equals(request.currency())) throw new UnsupportedCurrencyException();
        return transactionTemplate.execute(status -> {
            Account account = accounts.lockById(accountId).orElseThrow(AccountNotFoundException::new);
            if (!"ACTIVE".equals(account.status())) throw new AccountInactiveException();
            if (!CURRENCY.equals(account.currency()) || !request.currency().equals(account.currency()))
                throw new UnsupportedCurrencyException();
            if ("WITHDRAWAL".equals(type) && account.balance().compareTo(amount) < 0)
                throw new InsufficientBalanceException();
            BigDecimal updatedBalance = "DEPOSIT".equals(type)
                    ? account.balance().add(amount) : account.balance().subtract(amount);
            if (updatedBalance.compareTo(MAX_AMOUNT) > 0) throw new InvalidAmountException();
            if (accounts.updateBalance(accountId, updatedBalance.setScale(4, RoundingMode.UNNECESSARY)) != 1)
                throw new IllegalStateException("Locked account disappeared");
            adjustments.create(accountId, type, amount, request.currency(), actorUserId);
            audit.record(null, "ACCOUNT_" + type, Map.of("accountId", accountId,
                    "amount", amount.toPlainString(), "currency", request.currency(),
                    "actor", Long.toString(actorUserId)), actorUserId);
            return accounts.findById(accountId).orElseThrow(AccountNotFoundException::new);
        });
    }

    private static BigDecimal normalizeAmount(BigDecimal raw) {
        if (raw == null) throw new InvalidAmountException();
        try {
            BigDecimal normalized = raw.setScale(4, RoundingMode.UNNECESSARY);
            if (normalized.signum() <= 0 || normalized.compareTo(MAX_AMOUNT) > 0)
                throw new InvalidAmountException();
            return normalized;
        } catch (ArithmeticException ex) {
            throw new InvalidAmountException();
        }
    }
}
