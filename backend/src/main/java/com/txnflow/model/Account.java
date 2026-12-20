package com.txnflow.model;

import java.math.BigDecimal;
import java.time.Instant;

public record Account(long accountId, long userId, BigDecimal balance, String currency,
                      String status, long version, Instant createdAt) { }
