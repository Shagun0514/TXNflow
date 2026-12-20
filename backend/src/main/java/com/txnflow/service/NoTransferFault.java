package com.txnflow.service;

import org.springframework.stereotype.Component;

@Component
public class NoTransferFault implements TransferFaultProbe {
    @Override public void afterSenderDebit() { }
}
