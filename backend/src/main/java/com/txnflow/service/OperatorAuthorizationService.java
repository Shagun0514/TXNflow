package com.txnflow.service;

import com.txnflow.exception.OperatorAuthorizationException;
import org.springframework.stereotype.Service;
import com.txnflow.model.TxnFlowOidcUser;

@Service
public class OperatorAuthorizationService {
    public void requireOperator(TxnFlowOidcUser principal) {
        if (principal == null || principal.getAuthorities().stream()
                .noneMatch(authority -> "txnflow-operator".equals(authority.getAuthority())))
            throw new OperatorAuthorizationException(true);
    }
}
