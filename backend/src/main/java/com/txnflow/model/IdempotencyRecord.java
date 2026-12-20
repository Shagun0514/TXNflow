package com.txnflow.model;

public record IdempotencyRecord(String key, byte[] requestHash, long transactionId, String status) { }
