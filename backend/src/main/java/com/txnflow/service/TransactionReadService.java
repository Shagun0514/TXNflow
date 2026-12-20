package com.txnflow.service;

import com.txnflow.dto.TransactionView;
import com.txnflow.exception.ResourceNotFoundException;
import com.txnflow.repository.FinancialTransactionRepository;
import org.springframework.stereotype.Service;

@Service
public class TransactionReadService {
    private final FinancialTransactionRepository transactions;

    public TransactionReadService(FinancialTransactionRepository transactions) {
        this.transactions = transactions;
    }

    public TransactionView get(long transactionId, long authenticatedUserId) {
        return transactions.findOwnedByParticipant(transactionId, authenticatedUserId)
                .map(TransactionView::from)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction not found"));
    }
}
