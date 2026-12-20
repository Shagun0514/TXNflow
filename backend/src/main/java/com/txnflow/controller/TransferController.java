package com.txnflow.controller;

import com.txnflow.dto.TransferRequest;
import com.txnflow.model.TxnFlowOidcUser;
import com.txnflow.model.TransferResult;
import com.txnflow.service.TransferService;
import com.txnflow.service.TransactionReadService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

@RestController
@RequestMapping("/api/transactions")
public class TransferController {
    private final TransferService transfers;
    private final TransactionReadService transactionReads;

    public TransferController(TransferService transfers, TransactionReadService transactionReads) {
        this.transfers = transfers;
        this.transactionReads = transactionReads;
    }

    @PostMapping("/transfer")
    public ResponseEntity<?> transfer(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                      @Valid @RequestBody TransferRequest request,
                                      @AuthenticationPrincipal TxnFlowOidcUser principal) {
        TransferResult result = transfers.transfer(principal.userId(), idempotencyKey, request);
        HttpStatus status = "PENDING".equals(result.transaction().financialStatus())
                ? HttpStatus.ACCEPTED : (result.replayed() ? HttpStatus.OK : HttpStatus.CREATED);
        return ResponseEntity.status(status).body(result.transaction());
    }

    @GetMapping("/{transactionId}")
    public com.txnflow.dto.TransactionView get(@PathVariable long transactionId,
                                                @AuthenticationPrincipal TxnFlowOidcUser principal) {
        return transactionReads.get(transactionId, principal.userId());
    }
}
