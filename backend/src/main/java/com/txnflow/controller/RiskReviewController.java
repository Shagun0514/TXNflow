package com.txnflow.controller;

import com.txnflow.dto.ReviewDecisionRequest;
import com.txnflow.dto.RiskReviewItem;
import com.txnflow.dto.RiskRecoveryRequest;
import com.txnflow.repository.RiskReviewRepository;
import com.txnflow.service.OperatorAuthorizationService;
import com.txnflow.service.TransferService;
import com.txnflow.model.TxnFlowOidcUser;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.beans.factory.annotation.Value;

@RestController
@RequestMapping("/api/risk/reviews")
public class RiskReviewController {
    private final TransferService transfers;
    private final OperatorAuthorizationService authorization;
    private final RiskReviewRepository history;
    private final int staleAssessmentSeconds;
    public RiskReviewController(TransferService transfers, OperatorAuthorizationService authorization,
                                RiskReviewRepository history,
                                @Value("${txnflow.risk.stale-assessment-seconds:30}") int staleAssessmentSeconds) {
        this.transfers = transfers; this.authorization = authorization; this.history = history;
        this.staleAssessmentSeconds = staleAssessmentSeconds;
    }

    @GetMapping
    public Object pending(@AuthenticationPrincipal TxnFlowOidcUser principal) {
        authorization.requireOperator(principal);
        return transfers.pendingReviews().stream().map(transaction -> new RiskReviewItem(
                transaction.transactionId(), transaction.senderAccountId(), transaction.receiverAccountId(),
                transaction.amount().toPlainString(), transaction.currency(), transaction.financialStatus(),
                transaction.riskStatus(), transaction.riskScore(), transaction.riskLevel(),
                transaction.riskReason(), transaction.createdAt())).toList();
    }

    @GetMapping("/{transactionId}/history")
    public Object history(@AuthenticationPrincipal TxnFlowOidcUser principal, @PathVariable long transactionId) {
        authorization.requireOperator(principal);
        return Map.of("transactionId", transactionId, "reviews", history.history(transactionId),
                "attempts", history.attempts(transactionId));
    }

    @GetMapping("/metrics")
    public Object metrics(@AuthenticationPrincipal TxnFlowOidcUser principal) {
        authorization.requireOperator(principal);
        return history.metrics();
    }

    @GetMapping("/retries")
    public Object retries(@AuthenticationPrincipal TxnFlowOidcUser principal) {
        authorization.requireOperator(principal);
        return history.retryQueue(200, staleAssessmentSeconds);
    }

    @PostMapping("/{transactionId}/decision")
    public Object resolve(@AuthenticationPrincipal TxnFlowOidcUser principal,
                          @PathVariable long transactionId,
                          @Valid @RequestBody ReviewDecisionRequest request) {
        authorization.requireOperator(principal);
        return transfers.resolveReview(transactionId, principal, request.decision().toUpperCase(), request.note());
    }

    @PostMapping("/{transactionId}/recover")
    public Object recover(@AuthenticationPrincipal TxnFlowOidcUser principal,
                          @PathVariable long transactionId,
                          @Valid @RequestBody RiskRecoveryRequest request) {
        authorization.requireOperator(principal);
        return transfers.recoverRiskAssessment(transactionId, principal, request.note());
    }

}
