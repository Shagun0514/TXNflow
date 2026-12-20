package com.txnflow.controller;

import com.txnflow.dto.CreateAccountRequest;
import com.txnflow.dto.BalanceAdjustmentRequest;
import com.txnflow.model.Account;
import com.txnflow.service.AccountService;
import com.txnflow.service.BalanceAdjustmentService;
import com.txnflow.model.TxnFlowOidcUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {
    private final AccountService accounts;
    private final BalanceAdjustmentService adjustments;
    public AccountController(AccountService accounts, BalanceAdjustmentService adjustments) {
        this.accounts = accounts; this.adjustments = adjustments;
    }
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Account create(@Valid @RequestBody CreateAccountRequest request,
                          @AuthenticationPrincipal TxnFlowOidcUser principal) {
        return accounts.create(request, principal.userId());
    }
    @GetMapping("/{accountId}")
    public Account get(@PathVariable long accountId, @AuthenticationPrincipal TxnFlowOidcUser principal) {
        return accounts.get(accountId, principal.userId());
    }

    @PostMapping("/{accountId}/deposit")
    public Account deposit(@PathVariable long accountId,
                           @AuthenticationPrincipal TxnFlowOidcUser principal,
                           @Valid @RequestBody BalanceAdjustmentRequest request) {
        return adjustments.deposit(accountId, principal, request);
    }

    @PostMapping("/{accountId}/withdraw")
    public Account withdraw(@PathVariable long accountId,
                            @AuthenticationPrincipal TxnFlowOidcUser principal,
                            @Valid @RequestBody BalanceAdjustmentRequest request) {
        return adjustments.withdraw(accountId, principal, request);
    }
}
